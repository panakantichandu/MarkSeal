package com.markseal.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.markseal.IntegrationTest;
import com.markseal.common.UserInputException;
import com.markseal.seal.BatchRepository;
import com.markseal.seal.SealService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class IngestDatabaseTest extends IntegrationTest {

    @Autowired
    BatchRepository batches;
    @Autowired
    SealService sealService;

    @Test
    void validUploadCreatesDraftWithEveryRowAndAUniqueSalt() {
        Series series = newSeries();
        IngestService.Outcome outcome = ingest.uploadInitial(series.id(), csv(rows(1234)));

        assertTrue(outcome.report().ok(), () -> outcome.report().errors().toString());
        assertEquals(1234, outcome.report().rowsAccepted());
        assertNotNull(outcome.draftBatchId());
        assertEquals(1234, jdbc.queryForObject("SELECT count(*) FROM staging_record WHERE batch_id = ?",
                Integer.class, outcome.draftBatchId()));
        assertEquals(1234, jdbc.queryForObject("SELECT count(DISTINCT salt) FROM staging_record WHERE batch_id = ?",
                Integer.class, outcome.draftBatchId()));
        Map<String, Object> first = jdbc.queryForMap(
                "SELECT record_id, marks, source_row FROM staging_record WHERE batch_id = ? ORDER BY record_id LIMIT 1",
                outcome.draftBatchId());
        assertEquals("S00000:2026-T1:SUB100", first.get("record_id"));
        assertEquals(0, new BigDecimal("0.00").compareTo((BigDecimal) first.get("marks")));
        assertEquals(2, first.get("source_row"));
    }

    @Test
    void anyBadRowRejectsTheWholeUpload() {
        Series series = newSeries();
        IngestService.Outcome outcome = ingest.uploadInitial(series.id(), csv(rows(700) + "S9,X,SUB1,Y,abc,100,40\n"));

        assertFalse(outcome.report().ok());
        assertNull(outcome.draftBatchId());
        IngestReport.RowError error = outcome.report().errors().getFirst();
        assertEquals(702, error.row());
        assertEquals("marks", error.field());
        assertTrue(batches.latestForSeries(series.id()).isEmpty(), "nothing stored");
    }

    @Test
    void duplicatesAreFoundByTheDatabaseConstraintAcrossBatches() {
        Series series = newSeries();
        // Row 2 and row 602 are the same student and subject; they land in different JDBC batches.
        String body = rows(600) + "S00000,Someone,SUB100,Other,10,100,40\n";
        IngestService.Outcome outcome = ingest.uploadInitial(series.id(), csv(body));

        assertEquals(1, outcome.report().errorCount());
        IngestReport.RowError error = outcome.report().errors().getFirst();
        assertEquals(602, error.row());
        assertEquals("Duplicate: row 2 has the same student and subject.", error.problem());
        assertTrue(batches.latestForSeries(series.id()).isEmpty());
    }

    @Test
    void emptyFileIsRejected() {
        Series series = newSeries();
        IngestService.Outcome outcome = ingest.uploadInitial(series.id(), csv(""));
        assertFalse(outcome.report().ok());
        assertEquals("The file has a header but no data rows.", outcome.report().errors().getFirst().problem());
        assertTrue(batches.latestForSeries(series.id()).isEmpty());
    }

    @Test
    void reuploadReplacesDraftButFailedReuploadKeepsIt() {
        Series series = newSeries();
        var first = ingest.uploadInitial(series.id(), csv(rows(10)));
        var failed = ingest.uploadInitial(series.id(), csv("bad row\n"));
        assertFalse(failed.report().ok());
        assertEquals(10, count(first));

        var second = ingest.uploadInitial(series.id(), csv(rows(3)));
        assertEquals(first.draftBatchId(), second.draftBatchId());
        assertEquals(3, count(second));
    }

    @Test
    void uploadAfterSealingIsRefused() {
        Series series = newSeries();
        var outcome = ingest.uploadInitial(series.id(), csv(rows(5)));
        sealService.seal(outcome.draftBatchId());
        UserInputException e = assertThrows(UserInputException.class,
                () -> ingest.uploadInitial(series.id(), csv(rows(5))));
        assertTrue(e.getMessage().contains("correction"));
        assertEquals(List.of(1), jdbc.queryForList("SELECT version FROM batch WHERE series_id = ?", Integer.class, series.id()));
    }

    private int count(IngestService.Outcome outcome) {
        return jdbc.queryForObject("SELECT count(*) FROM staging_record WHERE batch_id = ?", Integer.class,
                outcome.draftBatchId());
    }
}

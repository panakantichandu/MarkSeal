package com.markseal.ingest;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.markseal.IntegrationTest;
import com.markseal.common.UserInputException;
import com.markseal.seal.Batch;
import com.markseal.seal.SealService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class CorrectionDatabaseTest extends IntegrationTest {

    private static final String REASON = "Re-marked after student appeal, ref APL-17";

    @Autowired
    SealService sealService;

    @Test
    void correctionCreatesLinkedVersionAndLeavesV1Untouched() {
        Series series = newSeries();
        Batch v1 = sealService.seal(ingest.uploadInitial(series.id(), csv(rows(50))).draftBatchId());
        List<Map<String, Object>> v1Rows = snapshot(v1.id());

        IngestService.Outcome outcome = ingest.uploadCorrection(series.id(), csv(
                "S00001,Student 1,SUB100,Subject 0,77.00,100,40\n"
                        + "S00002,Student 2,SUB103,Subject 3,12.5,100,40\n"), REASON);
        assertTrue(outcome.report().ok(), () -> outcome.report().errors().toString());
        assertEquals(2, outcome.report().rowsAccepted());

        Batch v2 = sealService.seal(outcome.draftBatchId());

        assertEquals(2, v2.version());
        assertEquals(v1.id(), v2.previousBatchId());
        assertArrayEquals(v1.root(), v2.previousRoot());
        assertNotEquals(v1.rootHex(), v2.rootHex());
        assertEquals(REASON, v2.correctionReason());
        assertEquals(50, v2.recordCount());
        assertEquals(v1Rows, snapshot(v1.id()), "version 1 is unchanged");

        // Exactly the two corrected records differ, each with a new salt; the rest keep theirs.
        List<Map<String, Object>> diff = jdbc.queryForList("""
                SELECT a.record_id, a.marks AS old_marks, b.marks AS new_marks, a.salt = b.salt AS same_salt
                FROM result_record a JOIN result_record b ON b.record_id = a.record_id
                WHERE a.batch_id = ? AND b.batch_id = ?
                  AND (a.marks, a.salt) IS DISTINCT FROM (b.marks, b.salt)
                ORDER BY a.record_id
                """, v1.id(), v2.id());
        assertEquals(List.of("S00001:2026-T1:SUB100", "S00002:2026-T1:SUB103"),
                diff.stream().map(r -> r.get("record_id")).toList());
        assertEquals("77.00", diff.get(0).get("new_marks").toString());
        assertEquals("12.50", diff.get(1).get("new_marks").toString());
        diff.forEach(r -> assertEquals(false, r.get("same_salt")));
    }

    @Test
    void unknownDuplicateAndUnchangedRowsAreReported() {
        Series series = newSeries();
        sealService.seal(ingest.uploadInitial(series.id(), csv(rows(10))).draftBatchId());
        String unchanged = rows(1).strip(); // row 0 exactly as sealed
        IngestService.Outcome outcome = ingest.uploadCorrection(series.id(), csv(
                "S99999,Nobody,SUB100,Subject 0,50,100,40\n"          // row 2: no such record
                        + "S00001,Student 1,SUB100,Subject 0,60,100,40\n"   // row 3: fine
                        + "S00001,Student 1,SUB100,Subject 0,61,100,40\n"   // row 4: duplicate of row 3
                        + unchanged + "\n"), REASON);                       // row 5: nothing changes

        assertFalse(outcome.report().ok());
        assertEquals(List.of(2L, 4L, 5L), outcome.report().errors().stream().map(IngestReport.RowError::row).toList());
        assertTrue(outcome.report().errors().get(0).problem().contains("has no result"));
        assertEquals("Duplicate: row 3 already corrects this result.", outcome.report().errors().get(1).problem());
        assertTrue(outcome.report().errors().get(2).problem().startsWith("Nothing changes"),
                () -> outcome.report().errors().get(2).problem());
        assertEquals(List.of(1), versions(series.id()), "rejected correction leaves no draft");
    }

    @Test
    void correctionRulesAreEnforced() {
        Series series = newSeries();
        assertThrows(UserInputException.class,
                () -> ingest.uploadCorrection(series.id(), csv(rows(1)), REASON), "nothing sealed yet");
        UUID draft = ingest.uploadInitial(series.id(), csv(rows(3))).draftBatchId();
        assertThrows(UserInputException.class,
                () -> ingest.uploadCorrection(series.id(), csv(rows(1)), REASON), "v1 still a draft");
        sealService.seal(draft);
        assertThrows(UserInputException.class,
                () -> ingest.uploadCorrection(series.id(), csv("S00000,Student 0,SUB100,Subject 0,1,100,40\n"), "short"),
                "reason too short");

        IngestService.Outcome open = ingest.uploadCorrection(series.id(),
                csv("S00000,Student 0,SUB100,Subject 0,1,100,40\n"), REASON);
        assertTrue(open.report().ok());
        assertThrows(UserInputException.class,
                () -> ingest.uploadCorrection(series.id(), csv("S00001,Student 0,SUB101,Subject 1,2,100,40\n"), REASON),
                "a correction draft is already open");

        ingest.discardDraft(open.draftBatchId());
        assertEquals(List.of(1), versions(series.id()));
        assertThrows(UserInputException.class, () -> ingest.discardDraft(draft), "sealed batch cannot be discarded");
    }

    private List<Integer> versions(UUID seriesId) {
        return jdbc.queryForList("SELECT version FROM batch WHERE series_id = ? ORDER BY version", Integer.class, seriesId);
    }

    private List<Map<String, Object>> snapshot(UUID batchId) {
        return jdbc.queryForList("SELECT leaf_index, record_id, marks, encode(salt, 'hex') AS salt FROM result_record "
                + "WHERE batch_id = ? ORDER BY leaf_index", batchId);
    }
}

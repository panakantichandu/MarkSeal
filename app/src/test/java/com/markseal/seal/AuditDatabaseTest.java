package com.markseal.seal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.markseal.IntegrationTest;
import com.markseal.ingest.Series;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class AuditDatabaseTest extends IntegrationTest {

    @Autowired
    SealService sealService;
    @Autowired
    AuditService auditService;

    private Batch sealed(int n) {
        Series series = newSeries();
        return sealService.seal(ingest.uploadInitial(series.id(), csv(rows(n))).draftBatchId());
    }

    @Autowired
    StatementService statements;

    @Test
    void comparesTheSealedRootWithThePublishedStatement() {
        Batch batch = sealed(40);
        AuditService.AuditResult unpublished = auditService.audit(batch.id());
        assertEquals(null, unpublished.rootMatchesGithub(), "statement not committed yet");
        assertTrue(unpublished.clean(), "records still match; the missing statement is shown separately");

        publish(batch.id(), statements.statementJson(batch.id()));
        AuditService.AuditResult published = auditService.audit(batch.id());
        assertEquals(Boolean.TRUE, published.rootMatchesGithub());
        assertTrue(published.clean());

        // The public statement says something else: the database's sealed root was replaced.
        publish(batch.id(), statements.statementJson(batch.id()).replace(batch.rootHex(), "ab".repeat(32)));
        AuditService.AuditResult contradicted = auditService.audit(batch.id());
        assertEquals(Boolean.FALSE, contradicted.rootMatchesGithub());
        assertFalse(contradicted.clean());
        assertEquals(Boolean.FALSE, auditService.latest(batch.id()).orElseThrow().rootMatchesGithub());
    }

    @Test
    void untouchedBatchPasses() {
        Batch batch = sealed(500);
        AuditService.AuditResult result = auditService.audit(batch.id());
        assertTrue(result.clean());
        assertEquals(500, result.recordsRead());
        assertTrue(result.altered().isEmpty());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM audit_node WHERE audit_id = ?", Integer.class,
                result.auditId()), "scratch nodes are not written when the root matches");
    }

    @Test
    void locatesExactlyTheAlteredRecords() {
        Batch batch = sealed(1000);
        tamper("result_record", "UPDATE result_record SET marks = marks + 1 WHERE batch_id = ? AND leaf_index IN (7, 500, 999)",
                batch.id());
        tamper("result_record", "UPDATE result_record SET student_name = 'Someone Else' WHERE batch_id = ? AND leaf_index = 123",
                batch.id());

        AuditService.AuditResult result = auditService.audit(batch.id());

        assertFalse(result.clean());
        assertFalse(result.rootMatches());
        assertTrue(result.nodeTreeMatches(), "sealed nodes were not touched");
        assertEquals(List.of(7, 123, 500, 999), result.altered().stream().map(AuditService.Finding::leafIndex).toList());
        assertEquals("S00001:2026-T1:SUB102", result.altered().get(0).recordId());
        assertEquals(0, result.unexplainedNodes());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM audit_node WHERE audit_id = ?", Integer.class,
                result.auditId()), "scratch nodes are removed");

        AuditService.AuditResult saved = auditService.latest(batch.id()).orElseThrow();
        assertEquals(result.altered(), saved.altered());
    }

    @Test
    void deletedAndUnhashableRowsAreReportedAsAltered() {
        Batch batch = sealed(64);
        tamper("result_record", "DELETE FROM result_record WHERE batch_id = ? AND leaf_index = 10", batch.id());
        tamper("result_record", "UPDATE result_record SET subject_name = ' ' WHERE batch_id = ? AND leaf_index = 40",
                batch.id());

        AuditService.AuditResult result = auditService.audit(batch.id());

        assertEquals(1, result.missingRows());
        assertEquals(63, result.recordsRead());
        assertEquals(List.of(10, 40), result.altered().stream().map(AuditService.Finding::leafIndex).toList());
        assertEquals(null, result.altered().get(0).recordId(), "a missing row has no record ID");
    }

    @Test
    void rewrittenNodeTableIsReported() {
        Batch batch = sealed(16);
        tamper("merkle_node", "UPDATE merkle_node SET hash = ? WHERE batch_id = ? AND level = 4", new byte[32], batch.id());

        AuditService.AuditResult result = auditService.audit(batch.id());

        assertTrue(result.rootMatches(), "records still match the sealed root");
        assertFalse(result.nodeTreeMatches());
        assertFalse(result.clean());
    }
}

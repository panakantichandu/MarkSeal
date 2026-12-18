package com.markseal.seal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.markseal.IntegrationTest;
import com.markseal.common.UserInputException;
import com.markseal.ingest.Series;
import com.markseal.merkle.MarkRecord;
import com.markseal.merkle.MerkleAlgorithm;
import com.markseal.merkle.MerkleProof;
import com.markseal.merkle.NodeRef;
import com.markseal.merkle.Sha256Hasher;
import com.markseal.merkle.TreeBuilder;
import com.markseal.merkle.TreeShape;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class SealDatabaseTest extends IntegrationTest {

    @Autowired
    SealService sealService;
    @Autowired
    StatementService statements;
    @Autowired
    JsonMapper jsonMapper;

    @Test
    void sealedRootIsIndependentlyReproducibleFromTheRows() {
        Series series = newSeries();
        UUID batchId = ingest.uploadInitial(series.id(), csv(rows(1003))).draftBatchId();

        Batch sealed = sealService.seal(batchId);

        assertEquals(Batch.Status.SEALED, sealed.status());
        assertEquals(1003, sealed.recordCount());
        assertEquals(MerkleAlgorithm.ID, sealed.algorithm());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM staging_record WHERE batch_id = ?", Integer.class, batchId));

        // Leaf order is record-ID order.
        List<String> ids = jdbc.queryForList("SELECT record_id FROM result_record WHERE batch_id = ? ORDER BY leaf_index",
                String.class, batchId);
        List<String> sorted = new ArrayList<>(ids);
        sorted.sort(null);
        assertEquals(sorted, ids);

        // Recompute the root in memory from the stored rows and salts.
        Sha256Hasher hasher = new Sha256Hasher();
        TreeBuilder tree = new TreeBuilder(hasher, (level, index, hash) -> {
        });
        jdbc.query("SELECT " + SealedRecords.COLUMNS + " FROM result_record WHERE batch_id = ? ORDER BY leaf_index",
                rs -> {
                    MarkRecord record = SealedRecords.markRecord(rs);
                    tree.addLeaf(hasher.leaf(SealedRecords.salt(rs), record));
                }, batchId);
        assertArrayEquals(tree.finish(), sealed.root());

        // Every node was stored once, and a proof built from stored nodes verifies.
        int expectedNodes = 0;
        for (int level = 0; level <= TreeShape.height(1003); level++) {
            expectedNodes += TreeShape.levelSize(1003, level);
        }
        assertEquals(expectedNodes, jdbc.queryForObject("SELECT count(*) FROM merkle_node WHERE batch_id = ?",
                Integer.class, batchId));
        Map<NodeRef, byte[]> nodes = new HashMap<>();
        jdbc.query("SELECT level, node_index, hash FROM merkle_node WHERE batch_id = ?",
                rs -> {
                    nodes.put(new NodeRef(rs.getInt(1), rs.getInt(2)), rs.getBytes(3));
                }, batchId);
        byte[] leaf = nodes.get(new NodeRef(0, 1002));
        assertTrue(MerkleProof.assemble(1002, 1003, nodes::get).verify(hasher, leaf, sealed.root()));
    }

    @Test
    void statementHasTheAgreedFieldsInOrder() throws Exception {
        Series series = newSeries();
        UUID batchId = ingest.uploadInitial(series.id(), csv(rows(8))).draftBatchId();
        Batch sealed = sealService.seal(batchId);

        String json = statements.statementJson(batchId);
        JsonNode node = jsonMapper.readTree(json);

        List<String> names = new ArrayList<>(node.propertyNames());
        assertEquals(List.of("format", "batchId", "seriesCode", "version", "recordCount", "algorithm", "root",
                "previousRoot", "sealedAt"), names);
        assertEquals("markseal-statement/1", node.get("format").asString());
        assertEquals(batchId.toString(), node.get("batchId").asString());
        assertEquals(series.code(), node.get("seriesCode").asString());
        assertEquals(1, node.get("version").asInt());
        assertEquals(8, node.get("recordCount").asInt());
        assertEquals(sealed.rootHex(), node.get("root").asString());
        assertTrue(node.get("previousRoot").isNull());
        assertTrue(node.get("sealedAt").asString().endsWith("Z"));
        assertTrue(json.endsWith("}\n"));
    }

    @Test
    void sealingTwiceIsRefused() {
        Series series = newSeries();
        UUID batchId = ingest.uploadInitial(series.id(), csv(rows(3))).draftBatchId();
        sealService.seal(batchId);
        assertThrows(UserInputException.class, () -> sealService.seal(batchId));
    }

    @Test
    void sealedDataCannotBeChangedThroughTheApplicationsConnection() {
        Series series = newSeries();
        UUID batchId = ingest.uploadInitial(series.id(), csv(rows(4))).draftBatchId();
        sealService.seal(batchId);

        assertThrows(DataAccessException.class,
                () -> jdbc.update("UPDATE result_record SET marks = 99 WHERE batch_id = ?", batchId));
        assertThrows(DataAccessException.class,
                () -> jdbc.update("DELETE FROM result_record WHERE batch_id = ?", batchId));
        assertThrows(DataAccessException.class,
                () -> jdbc.update("UPDATE merkle_node SET hash = hash WHERE batch_id = ?", batchId));
        assertThrows(DataAccessException.class,
                () -> jdbc.update("INSERT INTO merkle_node VALUES (?, 0, 99, ?)", batchId, new byte[32]));
        assertThrows(DataAccessException.class,
                () -> jdbc.update("UPDATE batch SET root = ? WHERE id = ?", new byte[32], batchId));
        assertThrows(DataAccessException.class,
                () -> jdbc.update("DELETE FROM batch WHERE id = ?", batchId));
        assertThrows(DataAccessException.class, () -> jdbc.execute("TRUNCATE result_record CASCADE"));
    }

    @Test
    void draftHasNoStatement() {
        Series series = newSeries();
        UUID batchId = ingest.uploadInitial(series.id(), csv(rows(2))).draftBatchId();
        assertThrows(UserInputException.class, () -> statements.statement(batchId));
        assertNull(jdbc.queryForObject("SELECT root FROM batch WHERE id = ?", byte[].class, batchId));
    }
}

package com.markseal.demo;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.markseal.merkle.MarkRecord;
import com.markseal.merkle.Sha256Hasher;
import com.markseal.merkle.TreeBuilder;
import com.markseal.merkle.TreeShape;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;

class DemoBatchTest {

    private static final HexFormat HEX = HexFormat.of();

    @Test
    void sixtyRecordsInRecordIdOrderWithEveryLevelStored() {
        DemoBatch.View view = new DemoBatch().view();
        assertEquals(60, view.recordCount());
        assertEquals(60, view.records().size());
        List<String> ids = view.records().stream().map(DemoBatch.DemoRecord::recordId).toList();
        List<String> sorted = new ArrayList<>(ids);
        sorted.sort(null);
        assertEquals(sorted, ids);
        assertEquals(TreeShape.height(60) + 1, view.levels().size());
        for (int level = 0; level < view.levels().size(); level++) {
            assertEquals(TreeShape.levelSize(60, level), view.levels().get(level).size());
        }
        assertEquals(view.root(), view.levels().getLast().getFirst());
    }

    @Test
    void rootIsReproducibleFromThePublishedRecordsAndSalts() {
        DemoBatch.View view = new DemoBatch().view();
        Sha256Hasher hasher = new Sha256Hasher();
        TreeBuilder tree = new TreeBuilder(hasher, (level, index, hash) ->
                assertEquals(view.levels().get(level).get(index), HEX.formatHex(hash), level + ":" + index));
        for (DemoBatch.DemoRecord r : view.records()) {
            tree.addLeaf(hasher.leaf(HEX.parseHex(r.salt()), new MarkRecord(r.recordId(), r.studentId(),
                    r.studentName(), r.term(), r.subjectCode(), r.subjectName(), r.marks(), r.maxMarks(), r.passMarks())));
        }
        assertArrayEquals(HEX.parseHex(view.root()), tree.finish());
    }

    @Test
    void theSameBatchOnEveryServer() {
        assertEquals(new DemoBatch().view(), new DemoBatch().view());
    }
}

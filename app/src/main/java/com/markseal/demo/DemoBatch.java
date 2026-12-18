package com.markseal.demo;

import com.markseal.merkle.MarkRecord;
import com.markseal.merkle.MerkleAlgorithm;
import com.markseal.merkle.Sha256Hasher;
import com.markseal.merkle.TreeBuilder;
import com.markseal.merkle.TreeShape;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import org.springframework.stereotype.Component;

/**
 * The sealed batch behind the "try to cheat" demo: 60 synthetic records (12 students x 5 subjects),
 * built once at startup with the same Merkle code as real batches and never stored in the database.
 * Visitors' edits happen only in their browser, so the demo keeps no state.
 *
 * <p>Its salts come from a fixed seed so the demo is the same on every server. That is fine here
 * because the whole batch, salts included, is public anyway; real batches use SecureRandom salts.
 * 60 is not a power of two, so the tree also shows unpaired nodes being promoted.
 */
@Component
public class DemoBatch {

    static final int STUDENTS = 12;
    static final int TERM_INDEX = DemoData.TERMS.size() - 1;
    private static final HexFormat HEX = HexFormat.of();

    public record DemoRecord(int leafIndex, String recordId, String studentId, String studentName, String term,
                             String subjectCode, String subjectName, String marks, String maxMarks,
                             String passMarks, String salt) {
    }

    /**
     * Everything a browser needs to recompute and inspect the tree. {@code levels.get(0)} are the
     * leaf hashes and the last level holds only the root.
     */
    public record View(String algorithm, int recordCount, String root, List<DemoRecord> records,
                       List<List<String>> levels) {
    }

    private final View view;

    public DemoBatch() {
        this.view = build();
    }

    public View view() {
        return view;
    }

    private static View build() {
        String term = DemoData.TERMS.get(TERM_INDEX);
        List<DemoData.Row> rows = new ArrayList<>(DemoData.term(TERM_INDEX)
                .subList(0, STUDENTS * DemoData.SUBJECTS.size()));
        rows.sort(Comparator.comparing(row -> row.recordId(term))); // leaf order = record-ID order, as when sealing

        int n = rows.size();
        String[][] levels = new String[TreeShape.height(n) + 1][];
        for (int level = 0; level < levels.length; level++) {
            levels[level] = new String[TreeShape.levelSize(n, level)];
        }
        Sha256Hasher hasher = new Sha256Hasher();
        TreeBuilder tree = new TreeBuilder(hasher, (level, index, hash) -> levels[level][index] = HEX.formatHex(hash));
        Random saltSource = new Random(DemoData.SEED + 300);
        List<DemoRecord> records = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            DemoData.Row row = rows.get(i);
            byte[] salt = new byte[MerkleAlgorithm.SALT_LENGTH];
            saltSource.nextBytes(salt);
            MarkRecord record = new MarkRecord(row.recordId(term), row.studentId(), row.studentName(), term,
                    row.subjectCode(), row.subjectName(), row.marks(), row.maxMarks(), row.passMarks());
            tree.addLeaf(hasher.leaf(salt, record));
            records.add(new DemoRecord(i, record.recordId(), record.studentId(), record.studentName(), term,
                    record.subjectCode(), record.subjectName(), record.marks(), record.maxMarks(),
                    record.passMarks(), HEX.formatHex(salt)));
        }
        String root = HEX.formatHex(tree.finish());
        return new View(MerkleAlgorithm.ID, n, root, List.copyOf(records),
                Arrays.stream(levels).map(List::of).toList());
    }
}

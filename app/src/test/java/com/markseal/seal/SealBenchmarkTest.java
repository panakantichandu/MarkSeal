package com.markseal.seal;

import com.markseal.IntegrationTest;
import com.markseal.ingest.IngestService;
import com.markseal.merkle.MarkRecord;
import com.markseal.merkle.Sha256Hasher;
import com.markseal.merkle.TreeBuilder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Wall-clock timings, not a JMH benchmark: each size runs once to warm up and then RUNS times,
 * and the median is printed. Run with: mvn -pl app test -Dgroups=benchmark -DexcludedTestGroups=
 */
@Tag("benchmark")
class SealBenchmarkTest extends IntegrationTest {

    private static final int[] SIZES = {1_000, 10_000, 100_000};
    private static final int RUNS = 3;

    @Autowired
    SealService sealService;

    @Test
    void measureSealing() {
        List<String> lines = new ArrayList<>();
        lines.add(String.format("%-9s %16s %16s %18s", "records", "ingest ms", "seal ms", "merkle-only ms"));
        for (int n : SIZES) {
            String csvBody = rows(n);
            runOnce(n, csvBody); // warm-up
            long[] ingestMs = new long[RUNS];
            long[] sealMs = new long[RUNS];
            long[] merkleMs = new long[RUNS];
            for (int r = 0; r < RUNS; r++) {
                long[] t = runOnce(n, csvBody);
                ingestMs[r] = t[0];
                sealMs[r] = t[1];
                merkleMs[r] = merkleOnly(n);
            }
            lines.add(String.format("%-9d %16d %16d %18d", n, median(ingestMs), median(sealMs), median(merkleMs)));
        }
        Runtime rt = Runtime.getRuntime();
        lines.add("JVM max heap: " + rt.maxMemory() / (1024 * 1024) + " MB, processors: " + rt.availableProcessors()
                + ", Java " + Runtime.version());
        System.out.println("\n=== MarkSeal sealing benchmark (median of " + RUNS + ") ===\n" + String.join("\n", lines));
    }

    private long[] runOnce(int n, String csvBody) {
        UUID seriesId = newSeries().id();
        long t0 = System.nanoTime();
        IngestService.Outcome outcome = ingest.uploadInitial(seriesId, csv(csvBody));
        long t1 = System.nanoTime();
        if (!outcome.report().ok()) {
            throw new AssertionError(outcome.report().errors().toString());
        }
        Batch batch = sealService.seal(outcome.draftBatchId());
        long t2 = System.nanoTime();
        if (batch.recordCount() != n) {
            throw new AssertionError("sealed " + batch.recordCount());
        }
        return new long[] {(t1 - t0) / 1_000_000, (t2 - t1) / 1_000_000};
    }

    /** Leaf hashing plus tree building in memory, no database. */
    private static long merkleOnly(int n) {
        Sha256Hasher hasher = new Sha256Hasher();
        byte[] salt = new byte[16];
        List<MarkRecord> records = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            records.add(new MarkRecord("S" + i + ":2026-T1:SUB1", "S" + i, "Student " + i, "2026-T1", "SUB1",
                    "Subject", (i % 100) + ".00", "100.00", "40.00"));
        }
        long t0 = System.nanoTime();
        TreeBuilder tree = new TreeBuilder(hasher, (level, index, hash) -> {
        });
        for (MarkRecord record : records) {
            tree.addLeaf(hasher.leaf(salt, record));
        }
        tree.finish();
        return (System.nanoTime() - t0) / 1_000_000;
    }

    private static long median(long[] values) {
        long[] copy = values.clone();
        Arrays.sort(copy);
        return copy[copy.length / 2];
    }
}

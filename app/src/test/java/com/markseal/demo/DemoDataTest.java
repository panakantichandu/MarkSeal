package com.markseal.demo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.markseal.ingest.CsvMarksReader;
import com.markseal.ingest.IngestReport;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DemoDataTest {

    @Test
    void fiveThousandValidRecordsAcrossFourTerms() {
        int total = 0;
        for (int t = 0; t < DemoData.TERMS.size(); t++) {
            List<DemoData.Row> rows = DemoData.term(t);
            assertEquals(DemoData.STUDENTS * 5, rows.size());
            IngestReport report = new IngestReport(100);
            List<CsvMarksReader.Row> accepted = new ArrayList<>();
            CsvMarksReader.read(new ByteArrayInputStream(DemoData.csv(rows).getBytes(StandardCharsets.UTF_8)),
                    report, accepted::add);
            assertTrue(report.ok(), () -> report.errors().toString());
            assertEquals(rows.size(), accepted.size());
            assertEquals(0, report.trimmedCells(), "generated data needs no clean-up");
            total += accepted.size();
        }
        assertEquals(5000, total);
    }

    @Test
    void theSameDataEveryRun() throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (int t = 0; t < DemoData.TERMS.size(); t++) {
            assertEquals(DemoData.term(t), DemoData.term(t));
            digest.update(DemoData.csv(DemoData.term(t)).getBytes(StandardCharsets.UTF_8));
        }
        digest.update(DemoData.csv(DemoData.correction(3, 12)).getBytes(StandardCharsets.UTF_8));
        // Fixed seed: this fingerprint of all generated CSV only changes if the generator changes.
        assertEquals(EXPECTED_FINGERPRINT, HexFormat.of().formatHex(digest.digest()));
    }

    // Measured on the first run. java.util.Random's sequence is fixed by its specification, so this
    // holds on every JVM.
    static final String EXPECTED_FINGERPRINT = "174b38a0ccc9b2040a8dc81690176da191948bf9447e14d2864cc96f28685d42";

    @Test
    void studentsKeepTheirNamesAcrossTerms() {
        Map<String, String> names = new HashMap<>();
        for (int t = 0; t < DemoData.TERMS.size(); t++) {
            for (DemoData.Row row : DemoData.term(t)) {
                String previous = names.putIfAbsent(row.studentId(), row.studentName());
                if (previous != null) {
                    assertEquals(previous, row.studentName());
                }
            }
        }
        assertEquals(DemoData.STUDENTS, names.size());
    }

    @Test
    void discreteMathsIsHarderThanTechnicalCommunication() {
        double maths = average(DemoData.term(0), "MA102");
        double english = average(DemoData.term(0), "EN104");
        assertTrue(maths + 10 < english, maths + " vs " + english);
    }

    @Test
    void correctionChangesDistinctMarksInEveryWay() {
        List<DemoData.Row> original = DemoData.term(3);
        Map<String, DemoData.Row> byId = new HashMap<>();
        original.forEach(row -> byId.put(row.recordId("x"), row));
        List<DemoData.Row> correction = DemoData.correction(3, 12);
        assertEquals(12, correction.size());
        Set<String> ids = new HashSet<>();
        int crossesPass = 0;
        int unusual = 0;
        for (DemoData.Row row : correction) {
            assertTrue(ids.add(row.recordId("x")));
            DemoData.Row before = byId.get(row.recordId("x"));
            assertNotEquals(before.marks(), row.marks());
            assertEquals(before.studentName(), row.studentName());
            double was = Double.parseDouble(before.marks());
            double now = Double.parseDouble(row.marks());
            boolean crosses = (was >= 40) != (now >= 40);
            crossesPass += crosses ? 1 : 0;
            unusual += crosses || Math.abs(now - was) >= 10 ? 1 : 0;
        }
        assertEquals(4, crossesPass);
        assertEquals(8, unusual, "4 crossing the pass mark + 4 large moves; 4 are ordinary");
    }

    @Test
    void marksAreRoundedToHalvesAndClamped() {
        assertEquals("0.00", DemoData.mark(-3));
        assertEquals("100.00", DemoData.mark(104.2));
        assertEquals("47.50", DemoData.mark(47.4));
        assertEquals("47.00", DemoData.mark(47.2));
    }

    private static double average(List<DemoData.Row> rows, String subject) {
        return rows.stream().filter(r -> r.subjectCode().equals(subject))
                .mapToDouble(r -> Double.parseDouble(r.marks())).average().orElseThrow();
    }
}

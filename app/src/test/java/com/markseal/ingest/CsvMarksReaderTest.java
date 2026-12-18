package com.markseal.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CsvMarksReaderTest {

    private static final String HEADER = "student_id,student_name,subject_code,subject_name,marks,max_marks,pass_marks\n";

    private record Result(IngestReport report, List<CsvMarksReader.Row> rows) {
        IngestReport.RowError only() {
            assertEquals(1, report.errors().size(), () -> "errors: " + report.errors());
            return report.errors().getFirst();
        }
    }

    private static Result read(byte[] bytes, int maxErrors) {
        IngestReport report = new IngestReport(maxErrors);
        List<CsvMarksReader.Row> rows = new ArrayList<>();
        CsvMarksReader.read(new ByteArrayInputStream(bytes), report, rows::add);
        return new Result(report, rows);
    }

    private static Result read(String csv) {
        return read(csv.getBytes(StandardCharsets.UTF_8), 1000);
    }

    @Test
    void validRowsAreCanonicalAndValuesUnchanged() {
        Result r = read(HEADER
                + "S001,Asha Rao,CS101,Programming,87,100,40\n"
                + "S002,\"Rao, Kiran\",CS101,Programming,87.5,100,40\n"
                + "S003,Zoë,CS101,Programming,087.05,100.0,40\n"
                + "S004,Li,CS101,Programming,0,100,40\n");
        assertTrue(r.report().ok(), () -> r.report().errors().toString());
        assertEquals(List.of("87.00", "87.50", "87.05", "0.00"), r.rows().stream().map(CsvMarksReader.Row::marks).toList());
        assertEquals("Rao, Kiran", r.rows().get(1).studentName());
        assertEquals("100.00", r.rows().get(2).maxMarks());
        assertEquals("S001:2026-T1:CS101", r.rows().getFirst().recordId("2026-T1"));
        assertEquals(2, r.rows().getFirst().rowNumber());
    }

    @ParameterizedTest(name = "marks \"{0}\" -> {1}")
    @CsvSource(delimiter = '|', value = {
            "87.555|More than 2 decimal places.",
            "-5|Negative marks are not allowed.",
            "eighty|Not a number.",
            "8,7|Not a number.",
            "1e2|Not a number.",
            ".5|Not a number.",
            "10000|Larger than 9999.99.",
            "101|Marks 101.00 exceed max_marks 100.00."})
    void badMarksAreReportedNotFixed(String marks, String problem) {
        Result r = read(HEADER + "S001,Asha,CS101,Prog,\"" + marks + "\",100,40\n");
        IngestReport.RowError error = r.only();
        assertEquals(2, error.row());
        assertEquals("marks", error.field());
        assertEquals(problem, error.problem());
        assertFalse(error.fix().isBlank());
        assertTrue(r.rows().isEmpty());
    }

    @Test
    void roundingIsNeverOffered() {
        IngestReport.RowError error = read(HEADER + "S001,Asha,CS101,Prog,87.555,100,40\n").only();
        assertTrue(error.fix().contains("never rounds"));
    }

    @Test
    void otherFieldRulesHaveRowFieldProblemAndFix() {
        Result r = read(HEADER
                + "S:01,Asha,CS101,Prog,1,100,40\n"         // row 2: colon in id
                + "S002,,CS101,Prog,1,100,40\n"             // row 3: empty name
                + "S003,Asha,CS101,Prog,1,0,0\n"            // row 4: max 0
                + "S004,Asha,CS101,Prog,1,100,140\n"        // row 5: pass > max
                + "S005,Asha,CS101,Prog,1,100\n"            // row 6: missing value
                + "S006," + "x".repeat(121) + ",CS101,Prog,1,100,40\n"  // row 7: too long
                + "S007,\"two\nlines\",CS101,Prog,1,100,40\n");  // row 8: control character
        List<IngestReport.RowError> errors = r.report().errors();
        assertEquals(List.of(2L, 3L, 4L, 5L, 6L, 7L, 8L), errors.stream().map(IngestReport.RowError::row).toList());
        assertEquals(List.of("student_id", "student_name", "max_marks", "pass_marks", "(row)", "student_name", "student_name"),
                errors.stream().map(IngestReport.RowError::field).toList());
        errors.forEach(e -> assertFalse(e.fix().isBlank()));
        assertTrue(r.rows().isEmpty());
    }

    @Test
    void headerProblemsStopReading() {
        Result missing = read("student_id,student_name,subject_code,subject_name,marks,max_marks\nS1,A,C,N,1,2\n");
        assertEquals("pass_marks", missing.only().field());
        assertEquals(1, missing.only().row());
        assertTrue(missing.report().stoppedEarly());

        Result unknown = read(HEADER.strip() + ",grade\n");
        assertEquals("grade", unknown.only().field());

        Result twice = read("student_id,STUDENT_ID,student_name,subject_code,subject_name,marks,max_marks,pass_marks\n");
        assertEquals("Column appears twice.", twice.only().problem());

        Result empty = read("");
        assertEquals("header", empty.only().field());
    }

    @Test
    void byteOrderMarkIsAcceptedAndBlankLinesKeepRowNumbers() {
        byte[] bom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        byte[] body = (HEADER + "S001,A,C1,N,1,2,1\n\nS002,A,C1,N,5,2,1\n").getBytes(StandardCharsets.UTF_8);
        byte[] bytes = new byte[bom.length + body.length];
        System.arraycopy(bom, 0, bytes, 0, bom.length);
        System.arraycopy(body, 0, bytes, bom.length, body.length);
        Result r = read(bytes, 1000);
        // Line 3 is blank, so the bad row is spreadsheet row 4.
        assertEquals(4, r.only().row());
        assertEquals(2, r.report().rowsRead());
    }

    @Test
    void invalidUtf8IsAFileProblem() {
        byte[] head = (HEADER + "S001,").getBytes(StandardCharsets.UTF_8);
        byte[] tail = ",C1,N,1,2,1\n".getBytes(StandardCharsets.UTF_8);
        byte[] bytes = new byte[head.length + 1 + tail.length];
        System.arraycopy(head, 0, bytes, 0, head.length);
        bytes[head.length] = (byte) 0xE9; // "é" in Windows-1252, invalid alone in UTF-8
        System.arraycopy(tail, 0, bytes, head.length + 1, tail.length);
        Result r = read(bytes, 1000);
        assertEquals("(file)", r.only().field());
        assertTrue(r.only().fix().contains("CSV UTF-8"));
        assertTrue(r.report().stoppedEarly());
    }

    @Test
    void unclosedQuoteIsAFileProblem() {
        Result r = read(HEADER + "S001,\"Asha,C1,N,1,2,1\n");
        assertEquals("(file)", r.only().field());
    }

    @Test
    void surroundingSpacesAreTrimmedAndCounted() {
        Result r = read(HEADER + " S001 ,Asha , C1,N, 87 ,100,40\n");
        assertTrue(r.report().ok());
        assertEquals("S001", r.rows().getFirst().studentId());
        assertEquals("87.00", r.rows().getFirst().marks());
        assertEquals(4, r.report().trimmedCells());
    }

    @Test
    void reportedErrorsAreCappedButCounted() {
        StringBuilder csv = new StringBuilder(HEADER);
        for (int i = 0; i < 1500; i++) {
            csv.append("S").append(i).append(",A,C1,N,bad,100,40\n");
        }
        Result r = read(csv.toString().getBytes(StandardCharsets.UTF_8), 1000);
        assertEquals(1000, r.report().errors().size());
        assertEquals(1500, r.report().errorCount());
        assertTrue(r.report().truncated());
    }
}

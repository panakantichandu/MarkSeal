package com.markseal.ingest;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.commons.csv.DuplicateHeaderMode;

/**
 * Streams a marks CSV and validates every row. Valid rows go to {@code sink}; every problem goes
 * to the report with its row, field and fix. One row is held in memory at a time.
 *
 * <p>Marks are never rounded or guessed. The only changes are: surrounding spaces are removed
 * (counted in the report), and a mark's notation is written with two decimals, which keeps its
 * value ({@code 87} and {@code 87.5} become {@code 87.00} and {@code 87.50}).
 */
public final class CsvMarksReader {

    public static final List<String> COLUMNS = List.of(
            "student_id", "student_name", "subject_code", "subject_name", "marks", "max_marks", "pass_marks");

    /** A validated row. Marks are canonical two-decimal strings. */
    public record Row(long rowNumber, String studentId, String studentName, String subjectCode,
                      String subjectName, String marks, String maxMarks, String passMarks) {

        public String recordId(String term) {
            return studentId + ":" + term + ":" + subjectCode;
        }
    }

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9-]{1,32}");
    private static final Pattern NUMBER = Pattern.compile("[0-9]+(?:\\.([0-9]+))?");
    private static final int MAX_TEXT = 120;

    private CsvMarksReader() {
    }

    public static void read(InputStream input, IngestReport report, Consumer<Row> sink) {
        CSVFormat format = CSVFormat.RFC4180.builder()
                .setHeader()
                .setSkipHeaderRecord(true)
                .setIgnoreEmptyLines(false) // keeps record numbers equal to spreadsheet rows
                .setDuplicateHeaderMode(DuplicateHeaderMode.DISALLOW)
                .get();
        long lastRow = 1;
        try (Reader reader = utf8Reader(input)) {
            CSVParser parser;
            try {
                parser = format.parse(reader); // reads the header row
            } catch (IllegalArgumentException e) {
                report.error(1, "header", "Header row is invalid: a column name is empty or repeated.",
                        "Use exactly these columns: " + String.join(",", COLUMNS));
                report.markStoppedEarly();
                return;
            }
            Map<String, Integer> columns = checkHeader(parser.getHeaderNames(), report);
            if (columns == null) {
                report.markStoppedEarly();
                return;
            }
            Iterator<CSVRecord> records = parser.iterator();
            while (records.hasNext()) {
                CSVRecord record = records.next();
                lastRow = record.getRecordNumber() + 1;
                if (record.size() == 1 && record.get(0).isBlank()) {
                    continue; // blank line
                }
                report.rowRead();
                Row row = validate(record, lastRow, columns, report);
                if (row != null) {
                    sink.accept(row);
                }
            }
        } catch (UncheckedIOException | IOException e) {
            fileProblem(e, lastRow + 1, report);
        }
    }

    private static Map<String, Integer> checkHeader(List<String> header, IngestReport report) {
        if (header == null || header.isEmpty()) {
            report.error(1, "header", "The file is empty or has no header row.",
                    "Add a first row with: " + String.join(",", COLUMNS));
            return null;
        }
        Map<String, Integer> positions = new HashMap<>();
        boolean ok = true;
        for (int i = 0; i < header.size(); i++) {
            String name = header.get(i).strip().toLowerCase(Locale.ROOT);
            if (!COLUMNS.contains(name)) {
                report.error(1, header.get(i), "Unknown column.", "Remove it, or rename it to one of: " + String.join(", ", COLUMNS));
                ok = false;
            } else if (positions.putIfAbsent(name, i) != null) {
                report.error(1, name, "Column appears twice.", "Keep one copy of the column.");
                ok = false;
            }
        }
        for (String required : COLUMNS) {
            if (!positions.containsKey(required)) {
                report.error(1, required, "Required column is missing.", "Add a column named " + required + ".");
                ok = false;
            }
        }
        return ok ? positions : null;
    }

    private static Row validate(CSVRecord record, long row, Map<String, Integer> columns, IngestReport report) {
        if (record.size() != columns.size()) {
            report.error(row, "(row)", "Row has " + record.size() + " values but the header has " + columns.size() + ".",
                    "Check for a missing or extra comma, or a value with a comma that needs quotes.");
            return null;
        }
        long errorsBefore = report.errorCount();
        String studentId = id(record, row, columns, "student_id", report);
        String studentName = text(record, row, columns, "student_name", report);
        String subjectCode = id(record, row, columns, "subject_code", report);
        String subjectName = text(record, row, columns, "subject_name", report);
        BigDecimal marks = mark(record, row, columns, "marks", report);
        BigDecimal maxMarks = mark(record, row, columns, "max_marks", report);
        BigDecimal passMarks = mark(record, row, columns, "pass_marks", report);

        if (maxMarks != null && maxMarks.signum() == 0) {
            report.error(row, "max_marks", "Maximum marks is 0.", "Enter the maximum possible marks, for example 100.");
            maxMarks = null;
        }
        if (marks != null && maxMarks != null && marks.compareTo(maxMarks) > 0) {
            report.error(row, "marks", "Marks " + marks.toPlainString() + " exceed max_marks " + maxMarks.toPlainString() + ".",
                    "Check the original mark sheet; MarkSeal will not cap it.");
        }
        if (passMarks != null && maxMarks != null && passMarks.compareTo(maxMarks) > 0) {
            report.error(row, "pass_marks", "Pass marks exceed max_marks.", "Check the subject's pass mark.");
        }
        if (report.errorCount() != errorsBefore) {
            return null;
        }
        return new Row(row, studentId, studentName, subjectCode, subjectName,
                marks.toPlainString(), maxMarks.toPlainString(), passMarks.toPlainString());
    }

    private static String cell(CSVRecord record, Map<String, Integer> columns, String field, IngestReport report) {
        String raw = record.get(columns.get(field));
        String stripped = raw.strip();
        if (!stripped.equals(raw)) {
            report.cellTrimmed();
        }
        return stripped;
    }

    private static String id(CSVRecord record, long row, Map<String, Integer> columns, String field, IngestReport report) {
        String value = cell(record, columns, field, report);
        if (value.isEmpty()) {
            report.error(row, field, "Value is empty.", "Fill in the " + field + ".");
            return null;
        }
        if (!ID.matcher(value).matches()) {
            report.error(row, field, "Must be 1-32 letters, digits or dashes.", "Remove spaces, colons and other symbols from the " + field + ".");
            return null;
        }
        return value;
    }

    private static String text(CSVRecord record, long row, Map<String, Integer> columns, String field, IngestReport report) {
        String value = cell(record, columns, field, report);
        if (value.isEmpty()) {
            report.error(row, field, "Value is empty.", "Fill in the " + field + ".");
            return null;
        }
        if (value.codePointCount(0, value.length()) > MAX_TEXT) {
            report.error(row, field, "Longer than " + MAX_TEXT + " characters.", "Shorten the " + field + ".");
            return null;
        }
        if (value.codePoints().anyMatch(Character::isISOControl)) {
            report.error(row, field, "Contains a control character such as a line break or tab.",
                    "Retype the value on a single line.");
            return null;
        }
        return value;
    }

    private static BigDecimal mark(CSVRecord record, long row, Map<String, Integer> columns, String field, IngestReport report) {
        String value = cell(record, columns, field, report);
        if (value.isEmpty()) {
            report.error(row, field, "Value is empty.", "Enter the mark; use 0 for a zero mark.");
            return null;
        }
        if (value.startsWith("-")) {
            report.error(row, field, "Negative marks are not allowed.", "Check the original mark sheet.");
            return null;
        }
        Matcher m = NUMBER.matcher(value);
        if (!m.matches()) {
            report.error(row, field, "Not a number.", "Use digits with an optional decimal point, such as 87 or 87.5 (no commas or letters).");
            return null;
        }
        if (m.group(1) != null && m.group(1).length() > 2) {
            report.error(row, field, "More than 2 decimal places.", "MarkSeal never rounds marks: correct the value in the file to at most 2 decimals.");
            return null;
        }
        BigDecimal number = new BigDecimal(value).setScale(2); // exact: at most 2 decimals
        if (number.compareTo(new BigDecimal("9999.99")) > 0) {
            report.error(row, field, "Larger than 9999.99.", "Check the value.");
            return null;
        }
        return number;
    }

    private static void fileProblem(Exception e, long row, IngestReport report) {
        Throwable cause = e instanceof UncheckedIOException u ? u.getCause() : e;
        if (cause instanceof CharacterCodingException) {
            report.error(row, "(file)", "The file is not UTF-8 text (problem at or after this row).",
                    "In your spreadsheet, save as \"CSV UTF-8\".");
        } else {
            report.error(row, "(file)", "The CSV could not be read past this row; a quote may be unclosed.",
                    "Check that every opening double quote has a closing one.");
        }
        report.markStoppedEarly();
    }

    /** Strict UTF-8 reader that skips the byte order mark Excel writes. */
    private static Reader utf8Reader(InputStream input) throws IOException {
        BufferedInputStream in = new BufferedInputStream(input);
        in.mark(3);
        byte[] bom = in.readNBytes(3);
        if (!(bom.length == 3 && (bom[0] & 0xFF) == 0xEF && (bom[1] & 0xFF) == 0xBB && (bom[2] & 0xFF) == 0xBF)) {
            in.reset();
        }
        return new InputStreamReader(in, StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT));
    }
}

package com.markseal.common;

import java.io.IOException;
import java.io.Writer;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;

/**
 * CSV writer for files staff will open in a spreadsheet. A cell that starts with a character a
 * spreadsheet treats as a formula is prefixed with an apostrophe, so it is shown as text.
 */
public final class SpreadsheetSafeCsv {

    private SpreadsheetSafeCsv() {
    }

    public static CSVPrinter printer(Writer out, String... header) throws IOException {
        return CSVFormat.RFC4180.builder().setHeader(header).get().print(out);
    }

    public static String neutralize(String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        return switch (value.charAt(0)) {
            case '=', '+', '-', '@', '\t', '\r', '\n' -> "'" + value;
            default -> value;
        };
    }

    public static void printRow(CSVPrinter printer, Object... values) throws IOException {
        for (Object value : values) {
            printer.print(value instanceof String s ? neutralize(s) : value);
        }
        printer.println();
    }
}

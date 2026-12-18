package com.markseal.common;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.StringWriter;
import org.apache.commons.csv.CSVPrinter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SpreadsheetSafeCsvTest {

    @ParameterizedTest
    @ValueSource(strings = {"=1+1", "+1", "-1", "@SUM(A1)", "\tx", "\rx", "=HYPERLINK(\"http://x\",\"y\")"})
    void formulaStartsAreNeutralized(String value) {
        assertEquals("'" + value, SpreadsheetSafeCsv.neutralize(value));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Asha", "87.00", "a=b", "", "'quoted"})
    void ordinaryValuesAreUnchanged(String value) {
        assertEquals(value, SpreadsheetSafeCsv.neutralize(value));
    }

    @Test
    void printedRowsAreNeutralized() throws IOException {
        StringWriter out = new StringWriter();
        CSVPrinter printer = SpreadsheetSafeCsv.printer(out, "name", "n");
        SpreadsheetSafeCsv.printRow(printer, "=cmd|' /C calc'!A0", 5);
        printer.flush();
        assertEquals("name,n\r\n'=cmd|' /C calc'!A0,5\r\n", out.toString());
    }
}

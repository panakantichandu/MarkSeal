package com.markseal.seal;

import com.markseal.common.SpreadsheetSafeCsv;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.util.List;
import javax.sql.DataSource;
import org.apache.commons.csv.CSVPrinter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read-only views of a batch's records for staff. Salts are never shown or exported. */
@Service
public class RecordQueries {

    public record RecordRow(String recordId, String studentId, String studentName, String subjectCode,
                            String subjectName, String marks, String maxMarks, String passMarks, boolean corrected) {
    }

    private final JdbcClient jdbc;
    private final JdbcTemplate streaming;

    public RecordQueries(DataSource dataSource, JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.streaming = new JdbcTemplate(dataSource);
        this.streaming.setFetchSize(SealService.BATCH_SIZE);
    }

    /** One page ordered by record ID, after {@code afterRecordId} (keyset pagination). */
    public List<RecordRow> page(Batch batch, String afterRecordId, int limit) {
        String sql = batch.sealed()
                ? """
                  SELECT record_id, student_id, student_name, subject_code, subject_name, marks, max_marks, pass_marks, false
                  FROM result_record WHERE batch_id = ? AND record_id > ? ORDER BY record_id LIMIT ?
                  """
                : """
                  SELECT record_id, student_id, student_name, subject_code, subject_name, marks, max_marks, pass_marks,
                         source_row IS NOT NULL
                  FROM staging_record WHERE batch_id = ? AND record_id > ? ORDER BY record_id LIMIT ?
                  """;
        // In a correction draft, rows set by the correction file have a source row.
        boolean correctionDraft = !batch.sealed() && batch.version() > 1;
        return jdbc.sql(sql).param(batch.id()).param(afterRecordId == null ? "" : afterRecordId).param(limit)
                .query((rs, row) -> new RecordRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getBigDecimal(6).toPlainString(), rs.getBigDecimal(7).toPlainString(),
                        rs.getBigDecimal(8).toPlainString(), correctionDraft && rs.getBoolean(9)))
                .list();
    }

    /** Streams a sealed batch as CSV with spreadsheet formulas neutralised. O(n) time, O(1) memory. */
    @Transactional(readOnly = true)
    public void exportCsv(Batch batch, Writer out) throws IOException {
        CSVPrinter printer = SpreadsheetSafeCsv.printer(out, "record_id", "leaf_index", "student_id", "student_name",
                "term", "subject_code", "subject_name", "marks", "max_marks", "pass_marks");
        try {
            streaming.query("""
                    SELECT record_id, leaf_index, student_id, student_name, term, subject_code, subject_name,
                           marks, max_marks, pass_marks
                    FROM result_record WHERE batch_id = ? ORDER BY leaf_index
                    """, rs -> {
                try {
                    SpreadsheetSafeCsv.printRow(printer, rs.getString(1), rs.getInt(2), rs.getString(3),
                            rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7),
                            rs.getBigDecimal(8).toPlainString(), rs.getBigDecimal(9).toPlainString(),
                            rs.getBigDecimal(10).toPlainString());
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }, batch.id());
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        printer.flush();
    }
}

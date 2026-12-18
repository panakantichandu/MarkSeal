package com.markseal.ingest;

import com.markseal.common.NotFoundException;
import com.markseal.common.UserInputException;
import com.markseal.merkle.Sha256Hasher;
import com.markseal.seal.Batch;
import com.markseal.seal.BatchRepository;
import java.io.InputStream;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Loads CSV uploads into draft batches. Each upload runs in one transaction and is either stored
 * completely or, if any row has a problem, not at all. Rows are written in JDBC batches of
 * {@value #BATCH_SIZE}, so memory use depends on the batch size, not the file size.
 */
@Service
public class IngestService {

    static final int BATCH_SIZE = 500;
    private static final int MIN_REASON = 10;
    private static final int MAX_REASON = 500;

    private final JdbcTemplate jdbcTemplate;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final SeriesRepository seriesRepository;
    private final BatchRepository batches;
    private final SecureRandom random;
    private final int maxReportedErrors;

    public IngestService(JdbcTemplate jdbcTemplate, JdbcClient jdbc, TransactionTemplate tx,
                         SeriesRepository seriesRepository, BatchRepository batches, SecureRandom random,
                         @Value("${markseal.ingest.max-reported-errors}") int maxReportedErrors) {
        this.jdbcTemplate = jdbcTemplate;
        this.jdbc = jdbc;
        this.tx = tx;
        this.seriesRepository = seriesRepository;
        this.batches = batches;
        this.random = random;
        this.maxReportedErrors = maxReportedErrors;
    }

    /** Result of an upload: the report, and the draft batch if the upload was stored. */
    public record Outcome(IngestReport report, UUID draftBatchId) {
    }

    /**
     * Loads the first version of a series. Uploading again before sealing replaces the draft.
     * Time: O(n) rows. Memory: O(batch size + reported errors).
     */
    public Outcome uploadInitial(UUID seriesId, InputStream csv) {
        return tx.execute(status -> {
            Series series = seriesRepository.lockForUpdate(seriesId).orElseThrow(() -> new NotFoundException("series"));
            Optional<Batch> latest = batches.latestForSeries(seriesId);
            UUID batchId;
            if (latest.isEmpty()) {
                batchId = batches.insertDraft(seriesId, 1, null, null, null);
            } else if (latest.get().sealed()) {
                throw new UserInputException("This series is already sealed. Upload a correction instead.");
            } else if (latest.get().version() > 1) {
                throw new UserInputException("A correction draft is open. Seal or discard it first.");
            } else {
                batchId = latest.get().id();
                jdbc.sql("DELETE FROM staging_record WHERE batch_id = ?").param(batchId).update();
            }

            IngestReport report = new IngestReport(maxReportedErrors);
            try (StagingInserter inserter = new StagingInserter(batchId, series.term(), report)) {
                CsvMarksReader.read(csv, report, inserter::add);
            }
            if (report.ok() && report.rowsRead() == 0) {
                report.error(2, "(file)", "The file has a header but no data rows.", "Add at least one result row.");
            }
            if (!report.ok()) {
                status.setRollbackOnly();
                return new Outcome(report, null);
            }
            return new Outcome(report, batchId);
        });
    }

    /**
     * Creates the next version of a sealed series: a copy of the latest sealed version with the
     * corrected rows applied. Each corrected row gets a new salt. Sealed rows are never updated.
     * Time: O(n) to copy the previous version (in SQL) plus O(c) for c corrected rows.
     */
    public Outcome uploadCorrection(UUID seriesId, InputStream csv, String reason) {
        String trimmedReason = reason == null ? "" : reason.strip();
        if (trimmedReason.length() < MIN_REASON || trimmedReason.length() > MAX_REASON) {
            throw new UserInputException("Give a reason for the correction (" + MIN_REASON + "-" + MAX_REASON + " characters).");
        }
        return tx.execute(status -> {
            Series series = seriesRepository.lockForUpdate(seriesId).orElseThrow(() -> new NotFoundException("series"));
            Batch latest = batches.latestForSeries(seriesId)
                    .orElseThrow(() -> new UserInputException("Nothing to correct: this series has no sealed version yet."));
            if (!latest.sealed()) {
                throw new UserInputException("Version " + latest.version() + " is still a draft. Seal or discard it first.");
            }
            UUID batchId = batches.insertDraft(seriesId, latest.version() + 1, latest.id(), latest.root(), trimmedReason);
            jdbc.sql("""
                    INSERT INTO staging_record (batch_id, record_id, student_id, student_name, subject_code,
                                                subject_name, marks, max_marks, pass_marks, salt, source_row)
                    SELECT ?, record_id, student_id, student_name, subject_code, subject_name,
                           marks, max_marks, pass_marks, salt, NULL
                    FROM result_record WHERE batch_id = ?
                    """).params(batchId, latest.id()).update();

            IngestReport report = new IngestReport(maxReportedErrors);
            try (CorrectionApplier applier = new CorrectionApplier(batchId, latest.version(), series.term(), report)) {
                CsvMarksReader.read(csv, report, applier::add);
            }
            if (report.ok() && report.rowsAccepted() == 0) {
                report.error(2, "(file)", "The file contains no corrected rows.", "Add the rows whose values change.");
            }
            if (!report.ok()) {
                status.setRollbackOnly();
                return new Outcome(report, null);
            }
            return new Outcome(report, batchId);
        });
    }

    /** Deletes an unsealed draft and its rows. */
    public void discardDraft(UUID batchId) {
        tx.executeWithoutResult(status -> {
            if (!batches.deleteDraft(batchId)) {
                throw new UserInputException("Only an unsealed draft can be discarded.");
            }
        });
    }

    private byte[] newSalt() {
        return Sha256Hasher.newSalt(random);
    }

    /** Inserts rows in batches; a duplicate record is detected by the primary key. */
    private final class StagingInserter implements AutoCloseable {
        private final UUID batchId;
        private final String term;
        private final IngestReport report;
        private final List<CsvMarksReader.Row> buffer = new ArrayList<>(BATCH_SIZE);

        StagingInserter(UUID batchId, String term, IngestReport report) {
            this.batchId = batchId;
            this.term = term;
            this.report = report;
        }

        void add(CsvMarksReader.Row row) {
            buffer.add(row);
            if (buffer.size() == BATCH_SIZE) {
                flush();
            }
        }

        @Override
        public void close() {
            flush();
        }

        private void flush() {
            if (buffer.isEmpty()) {
                return;
            }
            int[] counts = jdbcTemplate.batchUpdate("""
                    INSERT INTO staging_record (batch_id, record_id, student_id, student_name, subject_code,
                                                subject_name, marks, max_marks, pass_marks, salt, source_row)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (batch_id, record_id) DO NOTHING
                    """, new BatchPreparedStatementSetter() {
                @Override
                public void setValues(PreparedStatement ps, int i) throws SQLException {
                    CsvMarksReader.Row row = buffer.get(i);
                    ps.setObject(1, batchId);
                    ps.setString(2, row.recordId(term));
                    ps.setString(3, row.studentId());
                    ps.setString(4, row.studentName());
                    ps.setString(5, row.subjectCode());
                    ps.setString(6, row.subjectName());
                    ps.setBigDecimal(7, new BigDecimal(row.marks()));
                    ps.setBigDecimal(8, new BigDecimal(row.maxMarks()));
                    ps.setBigDecimal(9, new BigDecimal(row.passMarks()));
                    ps.setBytes(10, newSalt());
                    ps.setLong(11, row.rowNumber());
                }

                @Override
                public int getBatchSize() {
                    return buffer.size();
                }
            });
            List<CsvMarksReader.Row> duplicates = new ArrayList<>();
            int inserted = 0;
            for (int i = 0; i < counts.length; i++) {
                if (counts[i] == 0) {
                    duplicates.add(buffer.get(i));
                } else {
                    inserted++;
                }
            }
            report.addAccepted(inserted);
            if (!duplicates.isEmpty()) {
                Map<String, Long> firstRows = sourceRows(batchId, duplicates, term);
                for (CsvMarksReader.Row row : duplicates) {
                    report.error(row.rowNumber(), "student_id + subject_code",
                            "Duplicate: row " + firstRows.get(row.recordId(term)) + " has the same student and subject.",
                            "Keep only the correct one of the two rows.");
                }
            }
            buffer.clear();
        }
    }

    /** Applies corrected rows to the copied records, in batches. */
    private final class CorrectionApplier implements AutoCloseable {
        private final UUID batchId;
        private final int previousVersion;
        private final String term;
        private final IngestReport report;
        private final List<CsvMarksReader.Row> buffer = new ArrayList<>(BATCH_SIZE);

        CorrectionApplier(UUID batchId, int previousVersion, String term, IngestReport report) {
            this.batchId = batchId;
            this.previousVersion = previousVersion;
            this.term = term;
            this.report = report;
        }

        void add(CsvMarksReader.Row row) {
            buffer.add(row);
            if (buffer.size() == BATCH_SIZE) {
                flush();
            }
        }

        @Override
        public void close() {
            flush();
        }

        private void flush() {
            if (buffer.isEmpty()) {
                return;
            }
            // Only rows not yet changed by this file, and only if something actually differs.
            int[] counts = jdbcTemplate.batchUpdate("""
                    UPDATE staging_record
                    SET student_name = ?, subject_name = ?, marks = ?, max_marks = ?, pass_marks = ?,
                        salt = ?, source_row = ?
                    WHERE batch_id = ? AND record_id = ? AND source_row IS NULL
                      AND (student_name, subject_name, marks, max_marks, pass_marks)
                          IS DISTINCT FROM (?::text, ?::text, ?::numeric, ?::numeric, ?::numeric)
                    """, new BatchPreparedStatementSetter() {
                @Override
                public void setValues(PreparedStatement ps, int i) throws SQLException {
                    CsvMarksReader.Row row = buffer.get(i);
                    BigDecimal marks = new BigDecimal(row.marks());
                    BigDecimal max = new BigDecimal(row.maxMarks());
                    BigDecimal pass = new BigDecimal(row.passMarks());
                    ps.setString(1, row.studentName());
                    ps.setString(2, row.subjectName());
                    ps.setBigDecimal(3, marks);
                    ps.setBigDecimal(4, max);
                    ps.setBigDecimal(5, pass);
                    ps.setBytes(6, newSalt());
                    ps.setLong(7, row.rowNumber());
                    ps.setObject(8, batchId);
                    ps.setString(9, row.recordId(term));
                    ps.setString(10, row.studentName());
                    ps.setString(11, row.subjectName());
                    ps.setBigDecimal(12, marks);
                    ps.setBigDecimal(13, max);
                    ps.setBigDecimal(14, pass);
                }

                @Override
                public int getBatchSize() {
                    return buffer.size();
                }
            });
            List<CsvMarksReader.Row> rejected = new ArrayList<>();
            int changed = 0;
            for (int i = 0; i < counts.length; i++) {
                if (counts[i] == 0) {
                    rejected.add(buffer.get(i));
                } else {
                    changed++;
                }
            }
            report.addAccepted(changed);
            if (!rejected.isEmpty()) {
                explainRejected(rejected);
            }
            buffer.clear();
        }

        private void explainRejected(List<CsvMarksReader.Row> rejected) {
            Map<String, Long> existing = sourceRows(batchId, rejected, term);
            for (CsvMarksReader.Row row : rejected) {
                String recordId = row.recordId(term);
                if (!existing.containsKey(recordId)) {
                    report.error(row.rowNumber(), "student_id + subject_code",
                            "Version " + previousVersion + " has no result for this student and subject.",
                            "Corrections can only change existing results; check the student ID and subject code.");
                } else if (existing.get(recordId) != null && existing.get(recordId) != row.rowNumber()) {
                    report.error(row.rowNumber(), "student_id + subject_code",
                            "Duplicate: row " + existing.get(recordId) + " already corrects this result.",
                            "Keep only the correct one of the two rows.");
                } else {
                    report.error(row.rowNumber(), "(row)",
                            "Nothing changes: the values equal version " + previousVersion + ".",
                            "Remove this row from the correction file.");
                }
            }
        }
    }

    /** Record ID to the CSV row that set it (null if copied), for the given rows, in one query. */
    private Map<String, Long> sourceRows(UUID batchId, List<CsvMarksReader.Row> rows, String term) {
        String[] ids = rows.stream().map(r -> r.recordId(term)).distinct().toArray(String[]::new);
        Map<String, Long> out = new HashMap<>();
        jdbc.sql("SELECT record_id, source_row FROM staging_record WHERE batch_id = ? AND record_id = ANY(?)")
                .params(batchId, ids)
                .query(rs -> {
                    Number source = (Number) rs.getObject(2); // NULL for rows copied from the previous version
                    out.put(rs.getString(1), source == null ? null : source.longValue());
                });
        return out;
    }
}

package com.markseal.analytics;

import com.markseal.common.UserInputException;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Result statistics, computed entirely in PostgreSQL: only the aggregates leave the database.
 * Marks are compared as a percentage of each record's maximum, so subjects with different
 * maxima can be compared. Pass rates count subject results, not students.
 */
@Repository
public class AnalyticsQueries {

    /**
     * A mark change is unusual if it turns a pass into a fail (or back), or if it moves the mark by at
     * least this many percentage points of the maximum.
     */
    public static final int UNUSUAL_POINTS = 10;

    private static final String STATS = """
            round(100.0 * count(*) FILTER (WHERE r.marks >= r.pass_marks) / count(*), 1),
            round(avg(r.marks * 100 / r.max_marks), 1),
            round((percentile_cont(0.5) WITHIN GROUP (ORDER BY r.marks * 100 / r.max_marks))::numeric, 1)
            """;

    /** Every mark change between a sealed correction and the version before it. */
    private static final String CHANGES = """
            WITH changes AS (
                SELECT b.version, n.record_id, n.student_id, n.subject_code,
                       o.marks AS before, n.marks AS after, n.max_marks,
                       (o.marks >= o.pass_marks) <> (n.marks >= n.pass_marks) AS crosses_pass,
                       abs(n.marks * 100 / n.max_marks - o.marks * 100 / o.max_marks) >= :points AS large_move
                FROM batch b
                JOIN result_record n ON n.batch_id = b.id
                JOIN result_record o ON o.batch_id = b.previous_batch_id AND o.record_id = n.record_id
                WHERE b.series_id = :series AND b.status = 'SEALED' AND b.previous_batch_id IS NOT NULL
                  AND (o.marks, o.max_marks, o.pass_marks) IS DISTINCT FROM (n.marks, n.max_marks, n.pass_marks)
            )
            """;

    private final JdbcClient jdbc;

    public AnalyticsQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Summary(long records, long students, BigDecimal passRate, BigDecimal averagePercent,
                          BigDecimal medianPercent) {
    }

    public record SubjectStats(String subjectCode, String subjectName, long records, BigDecimal passRate,
                               BigDecimal averagePercent, BigDecimal medianPercent) {
    }

    public record TermStats(String term, long series, long records, BigDecimal passRate,
                            BigDecimal averagePercent, BigDecimal medianPercent) {
    }

    public record VersionChanges(int version, String reason, long changedMarks, long unusual) {
    }

    public record Change(int version, String recordId, String studentId, String subjectCode, BigDecimal before,
                         BigDecimal after, BigDecimal maxMarks, boolean crossesPass, boolean largeMove) {

        /** Keyset cursor for the next page: "version:recordId". */
        public String cursor() {
            return version + ":" + recordId;
        }
    }

    /** Totals for one sealed batch. O(n) over the batch's rows (median needs a sort: O(n log n)). */
    public Summary summary(UUID batchId) {
        return jdbc.sql("SELECT count(*), count(DISTINCT r.student_id), " + STATS
                        + " FROM result_record r WHERE r.batch_id = ?")
                .param(batchId)
                .query((rs, row) -> new Summary(rs.getLong(1), rs.getLong(2), rs.getBigDecimal(3),
                        rs.getBigDecimal(4), rs.getBigDecimal(5)))
                .single();
    }

    /** Per-subject statistics for one batch, hardest first (lowest pass rate, then lowest average). */
    public List<SubjectStats> subjects(UUID batchId) {
        return jdbc.sql("SELECT r.subject_code, min(r.subject_name), count(*), " + STATS + """
                        FROM result_record r WHERE r.batch_id = ?
                        GROUP BY r.subject_code
                        ORDER BY 4, 5, r.subject_code
                        """)
                .param(batchId)
                .query((rs, row) -> new SubjectStats(rs.getString(1), rs.getString(2), rs.getLong(3),
                        rs.getBigDecimal(4), rs.getBigDecimal(5), rs.getBigDecimal(6)))
                .list();
    }

    /**
     * Statistics per term over the latest sealed version of every series, oldest term first.
     * Terms are ordered as text, so codes like 2025-T1, 2025-T2, 2026-T1 sort chronologically.
     */
    public List<TermStats> terms(int maxTerms) {
        List<TermStats> newestFirst = jdbc.sql("""
                        WITH latest AS (
                            SELECT DISTINCT ON (b.series_id) b.id, b.series_id
                            FROM batch b WHERE b.status = 'SEALED'
                            ORDER BY b.series_id, b.version DESC
                        )
                        SELECT s.term, count(DISTINCT s.id), count(*),
                        """ + STATS + """
                        FROM latest l
                        JOIN result_series s ON s.id = l.series_id
                        JOIN result_record r ON r.batch_id = l.id
                        GROUP BY s.term
                        ORDER BY s.term COLLATE "C" DESC
                        LIMIT ?
                        """)
                .param(maxTerms)
                .query(AnalyticsQueries::termStats)
                .list();
        List<TermStats> oldestFirst = new ArrayList<>(newestFirst);
        Collections.reverse(oldestFirst);
        return oldestFirst;
    }

    /** For each sealed correction of a series: how many marks changed, and how many unusually. */
    public List<VersionChanges> versionChanges(UUID seriesId) {
        return jdbc.sql(CHANGES + """
                        SELECT b.version, b.correction_reason, count(c.record_id),
                               count(c.record_id) FILTER (WHERE c.crosses_pass OR c.large_move)
                        FROM batch b
                        LEFT JOIN changes c ON c.version = b.version
                        WHERE b.series_id = :series AND b.status = 'SEALED' AND b.previous_batch_id IS NOT NULL
                        GROUP BY b.version, b.correction_reason
                        ORDER BY b.version
                        """)
                .param("series", seriesId)
                .param("points", UNUSUAL_POINTS)
                .query((rs, row) -> new VersionChanges(rs.getInt(1), rs.getString(2), rs.getLong(3), rs.getLong(4)))
                .list();
    }

    /**
     * Unusual mark changes of a series, ordered by version then record ID, with keyset pagination.
     * {@code after} is a {@link Change#cursor()} from the previous page, or null for the first page.
     */
    public List<Change> unusualChanges(UUID seriesId, String after, int limit) {
        int afterVersion = 0;
        String afterRecord = "";
        if (after != null && !after.isEmpty()) {
            int colon = after.indexOf(':');
            try {
                afterVersion = Integer.parseInt(after.substring(0, Math.max(colon, 0)));
            } catch (NumberFormatException e) {
                throw new UserInputException("Invalid page cursor.");
            }
            afterRecord = after.substring(colon + 1);
        }
        return jdbc.sql(CHANGES + """
                        SELECT version, record_id, student_id, subject_code, before, after, max_marks,
                               crosses_pass, large_move
                        FROM changes
                        WHERE (crosses_pass OR large_move) AND (version, record_id) > (:afterVersion, :afterRecord)
                        ORDER BY version, record_id
                        LIMIT :limit
                        """)
                .param("series", seriesId)
                .param("points", UNUSUAL_POINTS)
                .param("afterVersion", afterVersion)
                .param("afterRecord", afterRecord)
                .param("limit", limit)
                .query((rs, row) -> new Change(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getBoolean(8),
                        rs.getBoolean(9)))
                .list();
    }

    private static TermStats termStats(ResultSet rs, int row) throws SQLException {
        return new TermStats(rs.getString(1), rs.getLong(2), rs.getLong(3), rs.getBigDecimal(4),
                rs.getBigDecimal(5), rs.getBigDecimal(6));
    }
}

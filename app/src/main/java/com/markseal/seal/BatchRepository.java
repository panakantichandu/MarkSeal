package com.markseal.seal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class BatchRepository {

    private static final String SELECT = """
            SELECT b.id, b.series_id, s.code, s.title, s.term, b.version, b.status, b.previous_batch_id,
                   b.previous_root, b.root, b.record_count, b.algorithm, b.correction_reason,
                   b.created_at, b.sealed_at
            FROM batch b JOIN result_series s ON s.id = b.series_id
            """;

    private final JdbcClient jdbc;

    public BatchRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Batch> find(UUID id) {
        return jdbc.sql(SELECT + " WHERE b.id = ?").param(id).query(BatchRepository::map).optional();
    }

    /** Locks the batch row until the transaction ends, so two requests cannot seal it at once. */
    public Optional<Batch> lockForUpdate(UUID id) {
        return jdbc.sql(SELECT + " WHERE b.id = ? FOR UPDATE OF b").param(id).query(BatchRepository::map).optional();
    }

    public Optional<Batch> latestForSeries(UUID seriesId) {
        return jdbc.sql(SELECT + " WHERE b.series_id = ? ORDER BY b.version DESC LIMIT 1")
                .param(seriesId).query(BatchRepository::map).optional();
    }

    /** The version students see: the newest sealed one (an open correction draft is ignored). */
    public Optional<Batch> latestSealedForSeries(UUID seriesId) {
        return jdbc.sql(SELECT + " WHERE b.series_id = ? AND b.status = 'SEALED' ORDER BY b.version DESC LIMIT 1")
                .param(seriesId).query(BatchRepository::map).optional();
    }

    /** Versions of a series, newest first, with keyset pagination on version. */
    public List<Batch> pageForSeries(UUID seriesId, Integer beforeVersion, int limit) {
        return jdbc.sql(SELECT + " WHERE b.series_id = ? AND b.version < ? ORDER BY b.version DESC LIMIT ?")
                .param(seriesId)
                .param(beforeVersion == null ? Integer.MAX_VALUE : beforeVersion)
                .param(limit)
                .query(BatchRepository::map).list();
    }

    public UUID insertDraft(UUID seriesId, int version, UUID previousBatchId, byte[] previousRoot, String reason) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO batch (id, series_id, version, status, previous_batch_id, previous_root, correction_reason)
                VALUES (?, ?, ?, 'DRAFT', ?, ?, ?)
                """)
                .params(id, seriesId, version, previousBatchId, previousRoot, reason)
                .update();
        return id;
    }

    public boolean deleteDraft(UUID id) {
        return jdbc.sql("DELETE FROM batch WHERE id = ? AND status = 'DRAFT'").param(id).update() == 1;
    }

    private static Batch map(ResultSet rs, int row) throws SQLException {
        return new Batch(
                rs.getObject(1, UUID.class),
                rs.getObject(2, UUID.class),
                rs.getString(3),
                rs.getString(4),
                rs.getString(5),
                rs.getInt(6),
                Batch.Status.valueOf(rs.getString(7)),
                rs.getObject(8, UUID.class),
                rs.getBytes(9),
                rs.getBytes(10),
                (Integer) rs.getObject(11),
                rs.getString(12),
                rs.getString(13),
                rs.getTimestamp(14).toInstant(),
                instant(rs.getTimestamp(15)));
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}

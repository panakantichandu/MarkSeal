package com.markseal.seal;

import com.markseal.common.NotFoundException;
import com.markseal.common.UserInputException;
import com.markseal.merkle.MerkleAlgorithm;
import com.markseal.merkle.Sha256Hasher;
import com.markseal.merkle.TreeBuilder;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SealService {

    static final int BATCH_SIZE = 500;

    private final JdbcClient jdbc;
    private final JdbcTemplate jdbcTemplate;
    private final JdbcTemplate streaming;
    private final BatchRepository batches;
    private final Clock clock;

    public SealService(DataSource dataSource, JdbcClient jdbc, JdbcTemplate jdbcTemplate,
                       BatchRepository batches, Clock clock) {
        this.jdbc = jdbc;
        this.jdbcTemplate = jdbcTemplate;
        this.streaming = new JdbcTemplate(dataSource);
        this.streaming.setFetchSize(BATCH_SIZE);
        this.batches = batches;
        this.clock = clock;
    }

    /**
     * Seals a draft in one transaction: copies its rows into the append-only table in record-ID
     * order (that order is the leaf order), streams them through the Merkle builder, writes every
     * node in batches of {@value #BATCH_SIZE}, and stores the root.
     *
     * <p>Time: O(n) hashes and inserts (plus the database's ordered read of n rows).
     * Memory: O(log n) for the tree plus one batch of nodes; rows are streamed with a cursor.
     */
    @Transactional
    public Batch seal(UUID batchId) {
        Batch batch = batches.lockForUpdate(batchId).orElseThrow(() -> new NotFoundException("batch"));
        if (batch.sealed()) {
            throw new UserInputException("Version " + batch.version() + " is already sealed.");
        }
        int copied = jdbc.sql("""
                INSERT INTO result_record (batch_id, leaf_index, record_id, student_id, student_name, term,
                                           subject_code, subject_name, marks, max_marks, pass_marks, salt)
                SELECT s.batch_id, (row_number() OVER (ORDER BY s.record_id) - 1)::int, s.record_id,
                       s.student_id, s.student_name, ser.term, s.subject_code, s.subject_name,
                       s.marks, s.max_marks, s.pass_marks, s.salt
                FROM staging_record s
                JOIN batch b ON b.id = s.batch_id
                JOIN result_series ser ON ser.id = b.series_id
                WHERE s.batch_id = ?
                """).param(batchId).update();
        if (copied == 0) {
            throw new UserInputException("Cannot seal an empty batch. Upload results first.");
        }

        Sha256Hasher hasher = new Sha256Hasher();
        NodeBatchWriter writer = new NodeBatchWriter(jdbcTemplate, NodeBatchWriter.Table.MERKLE_NODE, batchId, BATCH_SIZE);
        TreeBuilder tree = new TreeBuilder(hasher, writer);
        streaming.query("SELECT " + SealedRecords.COLUMNS + " FROM result_record WHERE batch_id = ? ORDER BY leaf_index",
                rs -> {
                    tree.addLeaf(hasher.leaf(SealedRecords.salt(rs), SealedRecords.markRecord(rs)));
                }, batchId);
        byte[] root = tree.finish();
        writer.flush();

        Instant sealedAt = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
        jdbc.sql("""
                UPDATE batch SET status = 'SEALED', root = ?, record_count = ?, algorithm = ?, sealed_at = ?
                WHERE id = ? AND status = 'DRAFT'
                """)
                .params(root, tree.leafCount(), MerkleAlgorithm.ID, Timestamp.from(sealedAt), batchId)
                .update();
        jdbc.sql("DELETE FROM staging_record WHERE batch_id = ?").param(batchId).update();
        return batches.find(batchId).orElseThrow();
    }
}

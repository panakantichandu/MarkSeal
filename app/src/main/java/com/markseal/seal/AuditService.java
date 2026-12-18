package com.markseal.seal;

import com.markseal.common.NotFoundException;
import com.markseal.common.UserInputException;
import com.markseal.merkle.MismatchLocator;
import com.markseal.merkle.NodeSink;
import com.markseal.merkle.Sha256Hasher;
import com.markseal.merkle.TreeBuilder;
import com.markseal.merkle.TreeShape;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Checks a sealed batch against its records: rebuilds the root from every stored row and, if it
 * differs, finds the altered records by descending only into subtrees whose hashes differ.
 */
@Service
public class AuditService {

    /** Stand-in leaf for a missing row; it can never equal a real SHA-256 leaf in practice. */
    private static final byte[] MISSING_LEAF = new byte[32];

    private final JdbcClient jdbc;
    private final JdbcTemplate jdbcTemplate;
    private final JdbcTemplate streaming;
    private final TransactionTemplate tx;
    private final BatchRepository batches;
    private final PublishedStatementClient published;
    private final Clock clock;

    public AuditService(DataSource dataSource, JdbcClient jdbc, JdbcTemplate jdbcTemplate, TransactionTemplate tx,
                        BatchRepository batches, PublishedStatementClient published, Clock clock) {
        this.jdbc = jdbc;
        this.jdbcTemplate = jdbcTemplate;
        this.streaming = new JdbcTemplate(dataSource);
        this.streaming.setFetchSize(SealService.BATCH_SIZE);
        this.tx = tx;
        this.batches = batches;
        this.published = published;
        this.clock = clock;
    }

    public record Finding(int leafIndex, String recordId) {
    }

    /**
     * @param rootMatchesGithub sealed root equals the root in the published statement; null if
     *                          the statement could not be fetched
     */
    public record AuditResult(UUID auditId, UUID batchId, Instant startedAt, Instant finishedAt,
                              int recordsRead, int missingRows, int unexpectedRows,
                              boolean rootMatches, boolean nodeTreeMatches, Boolean rootMatchesGithub,
                              List<Finding> altered, int unexplainedNodes) {

        /** True when every check that could run passed. */
        public boolean clean() {
            return rootMatches && nodeTreeMatches && missingRows == 0 && unexpectedRows == 0
                    && !Boolean.FALSE.equals(rootMatchesGithub);
        }
    }

    /**
     * Compares the sealed root with the published statement, then (in one transaction) pass 1
     * streams every record and rebuilds the root: O(n) time, O(log n) memory. Only if the root
     * differs, pass 2 rebuilds again while saving the nodes, then {@link MismatchLocator} compares
     * them with the sealed nodes: O(k log n) node reads in one query per level, for k altered records.
     */
    public AuditResult audit(UUID batchId) {
        Batch batch = batches.find(batchId).orElseThrow(() -> new NotFoundException("batch"));
        if (!batch.sealed()) {
            throw new UserInputException("Only a sealed version can be audited.");
        }
        Instant startedAt = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
        // Network call outside the transaction, so no database connection waits on GitHub.
        Boolean rootMatchesGithub = published.publishedRoot(batchId)
                .map(root -> MessageDigest.isEqual(root, batch.root()))
                .orElse(null);
        return tx.execute(status -> auditRecords(batch, startedAt, rootMatchesGithub));
    }

    private AuditResult auditRecords(Batch batch, Instant startedAt, Boolean rootMatchesGithub) {
        UUID batchId = batch.id();
        UUID auditId = UUID.randomUUID();
        int leafCount = batch.recordCount();

        Rebuild first = rebuild(batchId, leafCount, (level, index, hash) -> {
        });
        boolean rootMatches = MessageDigest.isEqual(first.root, batch.root());
        byte[] storedRoot = storedNode(batchId, TreeShape.height(leafCount), 0);
        boolean nodeTreeMatches = storedRoot != null && MessageDigest.isEqual(storedRoot, batch.root());

        List<Finding> altered = List.of();
        int unexplained = 0;
        if (!rootMatches) {
            NodeBatchWriter writer = new NodeBatchWriter(jdbcTemplate, NodeBatchWriter.Table.AUDIT_NODE, auditId,
                    SealService.BATCH_SIZE);
            rebuild(batchId, leafCount, writer);
            writer.flush();
            MismatchLocator.Result located = MismatchLocator.locate(leafCount,
                    nodeSource("SELECT node_index, hash FROM merkle_node WHERE batch_id = ? AND level = ? AND node_index = ANY(?)", batchId),
                    nodeSource("SELECT node_index, hash FROM audit_node WHERE audit_id = ? AND level = ? AND node_index = ANY(?)", auditId));
            altered = findings(batchId, located.alteredLeaves());
            unexplained = located.unexplainedNodes();
            jdbc.sql("DELETE FROM audit_node WHERE audit_id = ?").param(auditId).update();
        }

        Instant finishedAt = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
        AuditResult result = new AuditResult(auditId, batchId, startedAt, finishedAt, first.recordsRead,
                first.missingRows, first.unexpectedRows, rootMatches, nodeTreeMatches, rootMatchesGithub,
                altered, unexplained);
        save(result);
        return result;
    }

    public Optional<AuditResult> latest(UUID batchId) {
        Optional<AuditResult> run = jdbc.sql("""
                SELECT id, batch_id, started_at, finished_at, records_read, missing_rows, unexpected_rows,
                       root_matches, node_tree_matches, root_matches_github, unexplained_nodes
                FROM audit_run WHERE batch_id = ? ORDER BY finished_at DESC LIMIT 1
                """).param(batchId).query((rs, row) -> new AuditResult(
                rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getTimestamp(3).toInstant(), rs.getTimestamp(4).toInstant(),
                rs.getInt(5), rs.getInt(6), rs.getInt(7), rs.getBoolean(8), rs.getBoolean(9),
                (Boolean) rs.getObject(10), List.of(), rs.getInt(11))).optional();
        return run.map(r -> new AuditResult(r.auditId(), r.batchId(), r.startedAt(), r.finishedAt(), r.recordsRead(),
                r.missingRows(), r.unexpectedRows(), r.rootMatches(), r.nodeTreeMatches(), r.rootMatchesGithub(),
                jdbc.sql("SELECT leaf_index, record_id FROM audit_finding WHERE audit_id = ? ORDER BY leaf_index")
                        .param(r.auditId())
                        .query((rs, row) -> new Finding(rs.getInt(1), rs.getString(2))).list(),
                r.unexplainedNodes()));
    }

    private static final class Rebuild {
        byte[] root;
        int recordsRead;
        int missingRows;
        int unexpectedRows;
    }

    /**
     * Streams rows in leaf order. A gap in leaf positions gets a stand-in leaf, so positions stay
     * aligned with the sealed tree and the gap shows up as an altered record.
     */
    private Rebuild rebuild(UUID batchId, int leafCount, NodeSink sink) {
        Sha256Hasher hasher = new Sha256Hasher();
        TreeBuilder tree = new TreeBuilder(hasher, sink);
        Rebuild out = new Rebuild();
        int[] next = {0};
        streaming.query("SELECT " + SealedRecords.COLUMNS + " FROM result_record WHERE batch_id = ? ORDER BY leaf_index",
                rs -> {
                    int leafIndex = SealedRecords.leafIndex(rs);
                    out.recordsRead++;
                    if (leafIndex >= leafCount) {
                        out.unexpectedRows++;
                        return;
                    }
                    while (next[0] < leafIndex) {
                        tree.addLeaf(MISSING_LEAF);
                        out.missingRows++;
                        next[0]++;
                    }
                    byte[] leaf;
                    try {
                        leaf = hasher.leaf(SealedRecords.salt(rs), SealedRecords.markRecord(rs));
                    } catch (IllegalArgumentException unhashable) {
                        leaf = MISSING_LEAF; // e.g. a field edited to blank: reported as altered
                    }
                    tree.addLeaf(leaf);
                    next[0]++;
                }, batchId);
        while (next[0] < leafCount) {
            tree.addLeaf(MISSING_LEAF);
            out.missingRows++;
            next[0]++;
        }
        out.root = tree.finish();
        return out;
    }

    private byte[] storedNode(UUID batchId, int level, int index) {
        return jdbc.sql("SELECT hash FROM merkle_node WHERE batch_id = ? AND level = ? AND node_index = ?")
                .params(batchId, level, index)
                .query((rs, row) -> rs.getBytes(1)).optional().orElse(null);
    }

    private MismatchLocator.NodeSource nodeSource(String sql, UUID ownerId) {
        return (level, indexes) -> {
            Map<Integer, byte[]> out = new HashMap<>();
            Integer[] boxed = new Integer[indexes.length];
            for (int i = 0; i < indexes.length; i++) {
                boxed[i] = indexes[i];
            }
            jdbc.sql(sql).params(ownerId, level, boxed).query(rs -> {
                out.put(rs.getInt(1), rs.getBytes(2));
            });
            return out;
        };
    }

    private List<Finding> findings(UUID batchId, List<Integer> leaves) {
        if (leaves.isEmpty()) {
            return List.of();
        }
        Map<Integer, String> ids = new HashMap<>();
        jdbc.sql("SELECT leaf_index, record_id FROM result_record WHERE batch_id = ? AND leaf_index = ANY(?)")
                .params(batchId, leaves.toArray(Integer[]::new))
                .query(rs -> {
                    ids.put(rs.getInt(1), rs.getString(2));
                });
        List<Finding> out = new ArrayList<>(leaves.size());
        for (int leaf : leaves) {
            out.add(new Finding(leaf, ids.get(leaf)));
        }
        return List.copyOf(out);
    }

    private void save(AuditResult r) {
        jdbc.sql("""
                INSERT INTO audit_run (id, batch_id, started_at, finished_at, records_read, missing_rows,
                                       unexpected_rows, root_matches, node_tree_matches, root_matches_github,
                                       altered_count, unexplained_nodes)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """)
                .params(r.auditId(), r.batchId(), Timestamp.from(r.startedAt()), Timestamp.from(r.finishedAt()),
                        r.recordsRead(), r.missingRows(), r.unexpectedRows(), r.rootMatches(), r.nodeTreeMatches(),
                        r.rootMatchesGithub(), r.altered().size(), r.unexplainedNodes())
                .update();
        if (!r.altered().isEmpty()) {
            List<Object[]> rows = new ArrayList<>(r.altered().size());
            for (Finding f : r.altered()) {
                rows.add(new Object[] {r.auditId(), f.leafIndex(), f.recordId()});
            }
            jdbcTemplate.batchUpdate("INSERT INTO audit_finding (audit_id, leaf_index, record_id) VALUES (?, ?, ?)", rows);
        }
    }
}

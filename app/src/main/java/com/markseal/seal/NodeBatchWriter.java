package com.markseal.seal;

import com.markseal.merkle.NodeSink;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Buffers tree nodes and writes each full buffer with one {@code INSERT ... SELECT unnest(...)}
 * statement, so memory stays at one batch and each batch costs one database round trip.
 * Call {@link #flush()} after the tree is finished.
 */
final class NodeBatchWriter implements NodeSink {

    private final JdbcTemplate jdbc;
    private final String sql;
    private final UUID ownerId;
    private final Short[] levels;
    private final Integer[] indexes;
    private final byte[][] hashes;
    private int size;

    /** @param table merkle_node (keyed by batch_id) or audit_node (keyed by audit_id) */
    NodeBatchWriter(JdbcTemplate jdbc, Table table, UUID ownerId, int batchSize) {
        this.jdbc = jdbc;
        this.sql = table.insertSql;
        this.ownerId = ownerId;
        this.levels = new Short[batchSize];
        this.indexes = new Integer[batchSize];
        this.hashes = new byte[batchSize][];
    }

    enum Table {
        MERKLE_NODE("merkle_node", "batch_id"),
        AUDIT_NODE("audit_node", "audit_id");

        private final String insertSql;

        Table(String table, String ownerColumn) {
            this.insertSql = "INSERT INTO " + table + " (" + ownerColumn + ", level, node_index, hash) "
                    + "SELECT ?, l, i, h FROM unnest(?::smallint[], ?::int[], ?::bytea[]) AS t(l, i, h)";
        }
    }

    @Override
    public void accept(int level, int index, byte[] hash) {
        levels[size] = (short) level;
        indexes[size] = index;
        hashes[size] = hash;
        size++;
        if (size == hashes.length) {
            flush();
        }
    }

    void flush() {
        if (size == 0) {
            return;
        }
        int count = size;
        jdbc.update((Connection con) -> {
            PreparedStatement ps = con.prepareStatement(sql);
            ps.setObject(1, ownerId);
            ps.setArray(2, con.createArrayOf("int2", Arrays.copyOf(levels, count)));
            ps.setArray(3, con.createArrayOf("int4", Arrays.copyOf(indexes, count)));
            ps.setArray(4, con.createArrayOf("bytea", Arrays.copyOf(hashes, count)));
            return ps;
        });
        Arrays.fill(hashes, 0, count, null);
        size = 0;
    }
}

package com.markseal.verify;

import com.markseal.common.PublishingProperties;
import com.markseal.merkle.MerkleProof;
import com.markseal.merkle.NodeRef;
import com.markseal.seal.Batch;
import com.markseal.seal.BatchRepository;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Builds what a student's browser needs to check their own records, and nothing more. */
@Service
public class VerificationService {

    private static final HexFormat HEX = HexFormat.of();

    /** One record with its salt and inclusion proof (sibling hashes from the leaf upwards). */
    public record RecordProof(String recordId, String studentId, String studentName, String term,
                              String subjectCode, String subjectName, String marks, String maxMarks,
                              String passMarks, String salt, int leafIndex, List<String> siblings) {
    }

    /**
     * The server's view. The browser must not trust {@code root} or {@code recordCount}: it takes
     * both from the statement at {@code statementUrl} and uses these only as a labelled fallback.
     */
    public record VerificationResponse(String seriesCode, String seriesTitle, String term, UUID batchId,
                                       int version, String algorithm, int recordCount, String root,
                                       String previousRoot, String sealedAt, String correctionReason,
                                       String statementUrl, List<RecordProof> records) {
    }

    private final JdbcClient jdbc;
    private final BatchRepository batches;
    private final PublishingProperties publishing;

    public VerificationService(JdbcClient jdbc, BatchRepository batches, PublishingProperties publishing) {
        this.jdbc = jdbc;
        this.batches = batches;
        this.publishing = publishing;
    }

    /**
     * Looks up a token and returns the student's records in the latest sealed version with their
     * proofs. Empty for a malformed, unknown or replaced token, without saying which.
     *
     * <p>Cost for a student with s records in a batch of n: one indexed token lookup, one indexed
     * record lookup, and one query for all O(s log n) proof nodes.
     */
    @Transactional(readOnly = true)
    public Optional<VerificationResponse> lookup(String token) {
        Optional<byte[]> hash = VerificationToken.hash(token);
        if (hash.isEmpty()) {
            return Optional.empty();
        }
        Optional<TokenOwner> owner = jdbc.sql("""
                SELECT series_id, student_id FROM verification_token WHERE token_hash = ? AND revoked_at IS NULL
                """).param(hash.get())
                .query((rs, row) -> new TokenOwner(rs.getObject(1, UUID.class), rs.getString(2))).optional();
        if (owner.isEmpty()) {
            return Optional.empty();
        }
        Optional<Batch> sealed = batches.latestSealedForSeries(owner.get().seriesId());
        if (sealed.isEmpty()) {
            return Optional.empty();
        }
        Batch batch = sealed.get();
        List<StoredRecord> records = jdbc.sql("""
                SELECT leaf_index, record_id, student_id, student_name, term, subject_code, subject_name,
                       marks, max_marks, pass_marks, salt
                FROM result_record WHERE batch_id = ? AND student_id = ? ORDER BY leaf_index
                """).params(batch.id(), owner.get().studentId())
                .query((rs, row) -> new StoredRecord(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getString(7), rs.getBigDecimal(8).toPlainString(),
                        rs.getBigDecimal(9).toPlainString(), rs.getBigDecimal(10).toPlainString(), rs.getBytes(11)))
                .list();
        if (records.isEmpty()) {
            return Optional.empty(); // student not in the latest version
        }

        Map<NodeRef, byte[]> nodes = siblingNodes(batch, records);
        List<RecordProof> proofs = new ArrayList<>(records.size());
        for (StoredRecord r : records) {
            MerkleProof proof = MerkleProof.assemble(r.leafIndex(), batch.recordCount(), nodes::get);
            proofs.add(new RecordProof(r.recordId(), r.studentId(), r.studentName(), r.term(), r.subjectCode(),
                    r.subjectName(), r.marks(), r.maxMarks(), r.passMarks(), HEX.formatHex(r.salt()), r.leafIndex(),
                    proof.siblings().stream().map(HEX::formatHex).toList()));
        }
        return Optional.of(new VerificationResponse(batch.seriesCode(), batch.seriesTitle(), batch.term(), batch.id(),
                batch.version(), batch.algorithm(), batch.recordCount(), batch.rootHex(), batch.previousRootHex(),
                DateTimeFormatter.ISO_INSTANT.format(batch.sealedAt()), batch.correctionReason(),
                publishing.statementUrl(batch.id()), List.copyOf(proofs)));
    }

    /** Every sibling node the student's proofs need, in one query on the (batch, level, index) key. */
    private Map<NodeRef, byte[]> siblingNodes(Batch batch, List<StoredRecord> records) {
        Set<NodeRef> refs = new LinkedHashSet<>();
        for (StoredRecord r : records) {
            refs.addAll(MerkleProof.siblingRefs(r.leafIndex(), batch.recordCount()));
        }
        Map<NodeRef, byte[]> nodes = new HashMap<>();
        if (refs.isEmpty()) {
            return nodes; // a single-record batch needs no siblings
        }
        Short[] levels = new Short[refs.size()];
        Integer[] indexes = new Integer[refs.size()];
        int i = 0;
        for (NodeRef ref : refs) {
            levels[i] = (short) ref.level();
            indexes[i] = ref.index();
            i++;
        }
        jdbc.sql("""
                SELECT m.level, m.node_index, m.hash
                FROM unnest(?::smallint[], ?::int[]) AS want(level, node_index)
                JOIN merkle_node m ON m.batch_id = ? AND m.level = want.level AND m.node_index = want.node_index
                """).params(levels, indexes, batch.id())
                .query(rs -> {
                    nodes.put(new NodeRef(rs.getInt(1), rs.getInt(2)), rs.getBytes(3));
                });
        return nodes;
    }

    private record TokenOwner(UUID seriesId, String studentId) {
    }

    private record StoredRecord(int leafIndex, String recordId, String studentId, String studentName, String term,
                                String subjectCode, String subjectName, String marks, String maxMarks,
                                String passMarks, byte[] salt) {
    }
}

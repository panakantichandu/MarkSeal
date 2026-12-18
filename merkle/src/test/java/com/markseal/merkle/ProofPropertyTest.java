package com.markseal.merkle;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/**
 * Randomised property test with a fixed seed (reproducible): for random trees and random leaves,
 * the untouched proof verifies, and changing any record field, any salt bit, any proof node, the
 * leaf position or the root makes verification fail.
 *
 * <p>The tree size is not hashed into the root, so a proof can stay valid under a different
 * leaf count with the same path shape; verifiers must take the leaf count from the published
 * statement, not from the proof.
 */
class ProofPropertyTest {

    private static final int TRIALS = 300;
    private final Sha256Hasher hasher = new Sha256Hasher();

    private static final List<UnaryOperator<MarkRecord>> FIELD_CHANGES = List.of(
            r -> new MarkRecord(r.recordId() + "x", r.studentId(), r.studentName(), r.term(), r.subjectCode(), r.subjectName(), r.marks(), r.maxMarks(), r.passMarks()),
            r -> new MarkRecord(r.recordId(), r.studentId() + "x", r.studentName(), r.term(), r.subjectCode(), r.subjectName(), r.marks(), r.maxMarks(), r.passMarks()),
            r -> new MarkRecord(r.recordId(), r.studentId(), r.studentName() + "x", r.term(), r.subjectCode(), r.subjectName(), r.marks(), r.maxMarks(), r.passMarks()),
            r -> new MarkRecord(r.recordId(), r.studentId(), r.studentName(), r.term() + "x", r.subjectCode(), r.subjectName(), r.marks(), r.maxMarks(), r.passMarks()),
            r -> new MarkRecord(r.recordId(), r.studentId(), r.studentName(), r.term(), r.subjectCode() + "x", r.subjectName(), r.marks(), r.maxMarks(), r.passMarks()),
            r -> new MarkRecord(r.recordId(), r.studentId(), r.studentName(), r.term(), r.subjectCode(), r.subjectName() + "x", r.marks(), r.maxMarks(), r.passMarks()),
            r -> new MarkRecord(r.recordId(), r.studentId(), r.studentName(), r.term(), r.subjectCode(), r.subjectName(), nudge(r.marks()), r.maxMarks(), r.passMarks()),
            r -> new MarkRecord(r.recordId(), r.studentId(), r.studentName(), r.term(), r.subjectCode(), r.subjectName(), r.marks(), nudge(r.maxMarks()), r.passMarks()),
            r -> new MarkRecord(r.recordId(), r.studentId(), r.studentName(), r.term(), r.subjectCode(), r.subjectName(), r.marks(), r.maxMarks(), nudge(r.passMarks())));

    @Test
    void anyChangeBreaksVerification() {
        Random random = new Random(20261217);
        for (int trial = 0; trial < TRIALS; trial++) {
            int n = 1 + random.nextInt(200);
            List<MarkRecord> records = new ArrayList<>(n);
            List<byte[]> salts = new ArrayList<>(n);
            List<byte[]> leaves = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                records.add(Fixtures.record(i, random));
                salts.add(Fixtures.salt(random));
                leaves.add(hasher.leaf(salts.get(i), records.get(i)));
            }
            Fixtures.Built built = Fixtures.build(leaves);
            int leaf = random.nextInt(n);
            MarkRecord record = records.get(leaf);
            byte[] salt = salts.get(leaf);
            MerkleProof proof = MerkleProof.assemble(leaf, n, built.nodes().nodes::get);
            String context = "trial " + trial + " n=" + n + " leaf=" + leaf;

            assertTrue(proof.verify(hasher, hasher.leaf(salt, record), built.root()), context);

            for (int f = 0; f < FIELD_CHANGES.size(); f++) {
                MarkRecord changed = FIELD_CHANGES.get(f).apply(record);
                assertFalse(proof.verify(hasher, hasher.leaf(salt, changed), built.root()), context + " field " + f);
            }

            byte[] badSalt = salt.clone();
            int bit = random.nextInt(badSalt.length * 8);
            badSalt[bit / 8] ^= (byte) (1 << (bit % 8));
            assertFalse(proof.verify(hasher, hasher.leaf(badSalt, record), built.root()), context + " salt bit " + bit);

            byte[] goodLeaf = hasher.leaf(salt, record);
            List<byte[]> siblings = proof.siblings();
            for (int s = 0; s < siblings.size(); s++) {
                List<byte[]> tampered = proof.siblings();
                tampered.set(s, flipRandomBit(tampered.get(s), random));
                MerkleProof badProof = new MerkleProof(leaf, n, tampered);
                assertFalse(badProof.verify(hasher, goodLeaf, built.root()), context + " sibling " + s);
            }

            for (int other = 0; other < n; other++) {
                if (other != leaf && MerkleProof.siblingRefs(other, n).size() == siblings.size()) {
                    MerkleProof moved = new MerkleProof(other, n, siblings);
                    assertFalse(moved.verify(hasher, goodLeaf, built.root()), context + " moved to " + other);
                }
            }

            assertFalse(proof.verify(hasher, goodLeaf, flipRandomBit(built.root(), random)), context + " root");
        }
    }

    /** Changes a canonical mark by one hundredth, staying canonical. */
    private static String nudge(String mark) {
        int hundredths = Integer.parseInt(mark.replace(".", ""));
        return Fixtures.mark(hundredths == 999_999 ? hundredths - 1 : hundredths + 1);
    }

    private static byte[] flipRandomBit(byte[] value, Random random) {
        byte[] copy = value.clone();
        int bit = random.nextInt(copy.length * 8);
        copy[bit / 8] ^= (byte) (1 << (bit % 8));
        return copy;
    }
}

package com.markseal.merkle;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Inclusion proof for one leaf: its position, the tree size and the sibling hashes from the
 * leaf upwards. Left/right order is not stored; it is derived from the position, so a proof
 * cannot claim a different shape than the published tree.
 */
public final class MerkleProof {

    private final int leafIndex;
    private final int leafCount;
    private final byte[][] siblings;

    public MerkleProof(int leafIndex, int leafCount, List<byte[]> siblings) {
        TreeShape.requireLeafCount(leafCount);
        if (leafIndex < 0 || leafIndex >= leafCount) {
            throw new IllegalArgumentException("leafIndex out of range");
        }
        List<NodeRef> expected = siblingRefs(leafIndex, leafCount);
        if (siblings.size() != expected.size()) {
            throw new IllegalArgumentException(
                    "expected " + expected.size() + " sibling hashes, got " + siblings.size());
        }
        this.leafIndex = leafIndex;
        this.leafCount = leafCount;
        this.siblings = new byte[siblings.size()][];
        for (int i = 0; i < siblings.size(); i++) {
            byte[] sibling = siblings.get(i);
            Sha256Hasher.requireLength("sibling", sibling, MerkleAlgorithm.HASH_LENGTH);
            this.siblings[i] = sibling.clone();
        }
    }

    /**
     * Positions of the sibling nodes a proof needs, from the leaf upwards. Levels where the
     * ancestor is an unpaired, promoted node have no sibling and are skipped. Pass all of them to
     * one indexed lookup.
     *
     * <p>Time and space: O(log n).
     */
    public static List<NodeRef> siblingRefs(int leafIndex, int leafCount) {
        int height = TreeShape.height(leafCount);
        if (leafIndex < 0 || leafIndex >= leafCount) {
            throw new IllegalArgumentException("leafIndex out of range");
        }
        List<NodeRef> refs = new ArrayList<>(height);
        int index = leafIndex;
        for (int level = 0; level < height; level++) {
            int sibling = index ^ 1;
            if (sibling < TreeShape.levelSize(leafCount, level)) {
                refs.add(new NodeRef(level, sibling));
            }
            index >>>= 1;
        }
        return refs;
    }

    /**
     * Builds a proof from stored nodes.
     *
     * @param lookup returns the stored hash at a position, or null if it is missing
     * @throws IllegalStateException if a required node is missing
     */
    public static MerkleProof assemble(int leafIndex, int leafCount, Function<NodeRef, byte[]> lookup) {
        List<NodeRef> refs = siblingRefs(leafIndex, leafCount);
        List<byte[]> hashes = new ArrayList<>(refs.size());
        for (NodeRef ref : refs) {
            byte[] hash = lookup.apply(ref);
            if (hash == null) {
                throw new IllegalStateException("missing tree node at " + ref);
            }
            hashes.add(hash);
        }
        return new MerkleProof(leafIndex, leafCount, hashes);
    }

    /**
     * Recomputes the root from a leaf hash and this proof.
     *
     * <p>Time: O(log n) hashes. Space: O(1) beyond the proof.
     */
    public byte[] computeRoot(Sha256Hasher hasher, byte[] leafHash) {
        Sha256Hasher.requireLength("leafHash", leafHash, MerkleAlgorithm.HASH_LENGTH);
        int height = TreeShape.height(leafCount);
        byte[] hash = leafHash;
        int index = leafIndex;
        int next = 0;
        for (int level = 0; level < height; level++) {
            if ((index ^ 1) < TreeShape.levelSize(leafCount, level)) {
                byte[] sibling = siblings[next++];
                hash = (index & 1) == 0 ? hasher.node(hash, sibling) : hasher.node(sibling, hash);
            }
            index >>>= 1;
        }
        return hash;
    }

    /** True if the leaf hash and this proof lead to {@code expectedRoot}. */
    public boolean verify(Sha256Hasher hasher, byte[] leafHash, byte[] expectedRoot) {
        return MessageDigest.isEqual(computeRoot(hasher, leafHash), expectedRoot);
    }

    public int leafIndex() {
        return leafIndex;
    }

    public int leafCount() {
        return leafCount;
    }

    /** Copies of the sibling hashes, from the leaf upwards. */
    public List<byte[]> siblings() {
        List<byte[]> copy = new ArrayList<>(siblings.length);
        for (byte[] sibling : siblings) {
            copy.add(sibling.clone());
        }
        return copy;
    }
}

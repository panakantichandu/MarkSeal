package com.markseal.merkle;

import java.util.Objects;

/**
 * Builds an MS1 tree from leaf hashes supplied in leaf order, without holding the leaves.
 *
 * <p>A stack keeps at most one pending subtree per level. Each new leaf is pushed, and while
 * the two top subtrees have the same level they are combined. At the end, the smallest pending
 * subtree is promoted unchanged one level at a time until it meets its neighbour, which gives
 * the same tree as promoting the last node of every odd-sized level. Every node, including
 * each promoted copy, is passed to the {@link NodeSink} with its {@code (level, index)}.
 *
 * <p>Time: O(n) hashes for n leaves. Space: O(log n) (the stack and one counter per level).
 * Not thread-safe.
 */
public final class TreeBuilder {

    /** A tree of at most Integer.MAX_VALUE leaves has height 31, so 32 levels. */
    private static final int MAX_LEVELS = 32;

    private final Sha256Hasher hasher;
    private final NodeSink sink;
    private final byte[][] stackHash = new byte[MAX_LEVELS + 1][];
    private final int[] stackLevel = new int[MAX_LEVELS + 1];
    private final int[] nextIndex = new int[MAX_LEVELS];
    private int depth;
    private int leafCount;
    private boolean finished;

    public TreeBuilder(Sha256Hasher hasher, NodeSink sink) {
        this.hasher = Objects.requireNonNull(hasher, "hasher");
        this.sink = Objects.requireNonNull(sink, "sink");
    }

    /** Adds the next leaf hash, in leaf order. */
    public void addLeaf(byte[] leafHash) {
        if (finished) {
            throw new IllegalStateException("tree is already finished");
        }
        Sha256Hasher.requireLength("leafHash", leafHash, MerkleAlgorithm.HASH_LENGTH);
        if (leafCount == Integer.MAX_VALUE) {
            throw new IllegalStateException("too many leaves");
        }
        leafCount++;
        emit(0, leafHash);
        push(0, leafHash);
        combineEqualLevels();
    }

    /**
     * Completes the tree and returns its root.
     *
     * @throws IllegalStateException if no leaves were added: an empty batch cannot be sealed
     */
    public byte[] finish() {
        if (finished) {
            throw new IllegalStateException("tree is already finished");
        }
        if (leafCount == 0) {
            throw new IllegalStateException("cannot seal an empty batch");
        }
        while (depth > 1) {
            int top = depth - 1;
            int promotedLevel = stackLevel[top] + 1;
            emit(promotedLevel, stackHash[top]);
            stackLevel[top] = promotedLevel;
            combineEqualLevels();
        }
        finished = true;
        return stackHash[0].clone();
    }

    public int leafCount() {
        return leafCount;
    }

    private void combineEqualLevels() {
        while (depth >= 2 && stackLevel[depth - 1] == stackLevel[depth - 2]) {
            byte[] right = stackHash[--depth];
            byte[] left = stackHash[--depth];
            int parentLevel = stackLevel[depth] + 1;
            byte[] parent = hasher.node(left, right);
            emit(parentLevel, parent);
            push(parentLevel, parent);
        }
    }

    private void push(int level, byte[] hash) {
        stackLevel[depth] = level;
        stackHash[depth] = hash;
        depth++;
    }

    private void emit(int level, byte[] hash) {
        sink.accept(level, nextIndex[level]++, hash);
    }
}

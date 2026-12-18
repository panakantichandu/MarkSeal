package com.markseal.merkle;

/**
 * Shape of an MS1 tree. Because unpaired nodes are promoted, level {@code L} of a tree with
 * {@code n} leaves holds {@code ceil(n / 2^L)} nodes, and node {@code i} at level {@code L} has
 * parent {@code i / 2} at level {@code L + 1}.
 */
public final class TreeShape {

    private TreeShape() {
    }

    /** Number of nodes at {@code level}; level 0 holds the leaves. */
    public static int levelSize(int leafCount, int level) {
        requireLeafCount(leafCount);
        if (level < 0 || level > height(leafCount)) {
            throw new IllegalArgumentException("level out of range: " + level);
        }
        return ((leafCount - 1) >>> level) + 1;
    }

    /** Level of the root: 0 for a single leaf, {@code ceil(log2 n)} otherwise. */
    public static int height(int leafCount) {
        requireLeafCount(leafCount);
        return 32 - Integer.numberOfLeadingZeros(leafCount - 1);
    }

    static void requireLeafCount(int leafCount) {
        if (leafCount < 1) {
            throw new IllegalArgumentException("a tree needs at least one leaf");
        }
    }
}

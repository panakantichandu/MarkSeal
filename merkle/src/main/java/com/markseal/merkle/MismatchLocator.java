package com.markseal.merkle;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Finds the leaves where two trees of the same size differ, typically the sealed tree and a
 * tree rebuilt from the current records during an audit.
 */
public final class MismatchLocator {

    /** Fetches stored hashes for several positions on one level in a single lookup. */
    @FunctionalInterface
    public interface NodeSource {

        /** Returns index to hash for each position found; missing positions are left out. */
        Map<Integer, byte[]> fetch(int level, int[] indexes);
    }

    /**
     * @param alteredLeaves leaf indexes whose hashes differ, in ascending order
     * @param unexplainedNodes mismatched internal nodes whose children all match; non-zero means
     *                         a stored tree is internally inconsistent
     * @param nodesFetched positions requested from each source, for checking the cost
     */
    public record Result(List<Integer> alteredLeaves, int unexplainedNodes, int nodesFetched) {
    }

    private MismatchLocator() {
    }

    /**
     * Starts at the root and descends only into subtrees whose hashes differ.
     *
     * <p>Time: O(k log n) node comparisons for k altered leaves, in one lookup per level, so
     * O(log n) lookups. Space: O(k) for the current frontier.
     */
    public static Result locate(int leafCount, NodeSource expected, NodeSource actual) {
        int height = TreeShape.height(leafCount);
        int[] frontier = differing(height, new int[] {0}, expected, actual);
        int fetched = 1;
        int unexplained = 0;
        for (int level = height; level > 0 && frontier.length > 0; level--) {
            int childLevelSize = TreeShape.levelSize(leafCount, level - 1);
            int[] children = new int[frontier.length * 2];
            int count = 0;
            for (int parent : frontier) {
                children[count++] = parent * 2;
                if (parent * 2 + 1 < childLevelSize) {
                    children[count++] = parent * 2 + 1;
                }
            }
            int[] candidates = Arrays.copyOf(children, count);
            fetched += count;
            int[] mismatched = differing(level - 1, candidates, expected, actual);
            unexplained += countParentsWithoutMismatchedChild(frontier, mismatched);
            frontier = mismatched;
        }
        List<Integer> leaves = new ArrayList<>(frontier.length);
        for (int index : frontier) {
            leaves.add(index);
        }
        return new Result(List.copyOf(leaves), unexplained, fetched);
    }

    private static int[] differing(int level, int[] indexes, NodeSource expected, NodeSource actual) {
        Map<Integer, byte[]> left = expected.fetch(level, indexes);
        Map<Integer, byte[]> right = actual.fetch(level, indexes);
        int[] out = new int[indexes.length];
        int count = 0;
        for (int index : indexes) {
            byte[] a = left.get(index);
            byte[] b = right.get(index);
            if (a == null || b == null || !MessageDigest.isEqual(a, b)) {
                out[count++] = index;
            }
        }
        return Arrays.copyOf(out, count);
    }

    /** Both arrays are ascending, because children are generated in parent order. */
    private static int countParentsWithoutMismatchedChild(int[] parents, int[] mismatchedChildren) {
        int unexplained = 0;
        int c = 0;
        for (int parent : parents) {
            boolean found = false;
            while (c < mismatchedChildren.length && mismatchedChildren[c] / 2 == parent) {
                found = true;
                c++;
            }
            if (!found) {
                unexplained++;
            }
        }
        return unexplained;
    }
}

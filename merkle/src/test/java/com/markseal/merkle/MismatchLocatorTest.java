package com.markseal.merkle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

class MismatchLocatorTest {

    @ParameterizedTest(name = "n={0}, k={1}")
    @CsvSource({"1000,0", "1000,1", "1000,2", "1000,5", "1000,17", "7,1", "7,7", "1,1", "3,1"})
    void findsExactlyTheAlteredLeaves(int n, int k) {
        Random random = new Random(31L * n + k);
        List<byte[]> sealedLeaves = Fixtures.randomLeaves(n, random);
        TreeSet<Integer> altered = new TreeSet<>();
        while (altered.size() < k) {
            altered.add(random.nextInt(n));
        }
        List<byte[]> currentLeaves = new ArrayList<>(sealedLeaves);
        for (int index : altered) {
            byte[] changed = currentLeaves.get(index).clone();
            changed[0] ^= 1;
            currentLeaves.set(index, changed);
        }

        Fixtures.Built sealed = Fixtures.build(sealedLeaves);
        Fixtures.Built current = Fixtures.build(currentLeaves);
        MismatchLocator.Result result =
                MismatchLocator.locate(n, sealed.nodes().source(), current.nodes().source());

        assertEquals(List.copyOf(altered), result.alteredLeaves());
        assertEquals(0, result.unexplainedNodes());
        // O(k log n): at most two children per mismatched node per level, plus the root.
        int bound = 1 + 2 * k * TreeShape.height(n);
        assertTrue(result.nodesFetched() <= bound,
                "fetched " + result.nodesFetched() + " > bound " + bound);
    }

    @Test
    void reportsInconsistentStoredTree() {
        int n = 64;
        List<byte[]> leaves = Fixtures.randomLeaves(n, new Random(5));
        Fixtures.Built sealed = Fixtures.build(leaves);
        Fixtures.Built tampered = Fixtures.build(leaves);
        // Replace the root and one internal node, without touching any leaf.
        byte[] fake = new byte[32];
        tampered.nodes().nodes.put(new NodeRef(TreeShape.height(n), 0), fake);
        tampered.nodes().nodes.put(new NodeRef(TreeShape.height(n) - 1, 0), fake);

        MismatchLocator.Result result =
                MismatchLocator.locate(n, sealed.nodes().source(), tampered.nodes().source());

        assertTrue(result.alteredLeaves().isEmpty());
        assertEquals(1, result.unexplainedNodes());
    }

    @Test
    void missingNodeCountsAsMismatch() {
        int n = 8;
        List<byte[]> leaves = Fixtures.randomLeaves(n, new Random(9));
        Fixtures.Built sealed = Fixtures.build(leaves);
        Fixtures.Built damaged = Fixtures.build(leaves);
        damaged.nodes().nodes.remove(new NodeRef(0, 5));
        damaged.nodes().nodes.remove(new NodeRef(1, 2));
        damaged.nodes().nodes.remove(new NodeRef(2, 1));
        damaged.nodes().nodes.remove(new NodeRef(3, 0));

        MismatchLocator.Result result =
                MismatchLocator.locate(n, sealed.nodes().source(), damaged.nodes().source());

        assertEquals(List.of(5), result.alteredLeaves());
    }
}

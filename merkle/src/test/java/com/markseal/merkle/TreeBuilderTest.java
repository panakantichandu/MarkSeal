package com.markseal.merkle;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TreeBuilderTest {

    private final Sha256Hasher hasher = new Sha256Hasher();

    @Test
    void zeroLeavesIsRejected() {
        TreeBuilder builder = new TreeBuilder(hasher, (level, index, hash) -> {
        });
        IllegalStateException e = assertThrows(IllegalStateException.class, builder::finish);
        assertEquals("cannot seal an empty batch", e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 7, 8, 1000})
    void matchesReferenceTreeAndEveryLeafProves(int n) {
        List<byte[]> leaves = Fixtures.randomLeaves(n, new Random(n));
        Fixtures.Built built = Fixtures.build(leaves);
        List<List<byte[]>> reference = Fixtures.referenceLevels(leaves);

        // Same root, and every stored node equals the reference node at the same position.
        assertArrayEquals(reference.getLast().getFirst(), built.root());
        assertEquals(reference.size() - 1, TreeShape.height(n));
        int stored = 0;
        for (int level = 0; level < reference.size(); level++) {
            List<byte[]> expectedLevel = reference.get(level);
            assertEquals(TreeShape.levelSize(n, level), expectedLevel.size());
            for (int i = 0; i < expectedLevel.size(); i++) {
                assertArrayEquals(expectedLevel.get(i), built.nodes().nodes.get(new NodeRef(level, i)),
                        "node " + level + "/" + i);
                stored++;
            }
        }
        assertEquals(stored, built.nodes().nodes.size(), "no extra nodes");

        for (int i = 0; i < n; i++) {
            MerkleProof proof = MerkleProof.assemble(i, n, built.nodes().nodes::get);
            assertTrue(proof.verify(hasher, leaves.get(i), built.root()), "leaf " + i);
        }
    }

    @Test
    void everySizeUpTo300MatchesReference() {
        Random random = new Random(7);
        List<byte[]> leaves = Fixtures.randomLeaves(300, random);
        for (int n = 1; n <= 300; n++) {
            List<byte[]> prefix = leaves.subList(0, n);
            assertArrayEquals(Fixtures.referenceLevels(prefix).getLast().getFirst(),
                    Fixtures.build(prefix).root(), "n=" + n);
        }
    }

    @Test
    void singleLeafIsItsOwnRoot() {
        byte[] leaf = Fixtures.randomLeaves(1, new Random(1)).getFirst();
        Fixtures.Built built = Fixtures.build(List.of(leaf));
        assertArrayEquals(leaf, built.root());
        assertEquals(0, MerkleProof.siblingRefs(0, 1).size());
    }

    @Test
    void threeLeavesPromoteTheThirdUnchanged() {
        List<byte[]> l = Fixtures.randomLeaves(3, new Random(3));
        byte[] expected = hasher.node(hasher.node(l.get(0), l.get(1)), l.get(2));
        assertArrayEquals(expected, Fixtures.build(l).root());
    }

    @Test
    void sevenLeavesShape() {
        List<byte[]> l = Fixtures.randomLeaves(7, new Random(7));
        byte[] left = hasher.node(hasher.node(l.get(0), l.get(1)), hasher.node(l.get(2), l.get(3)));
        byte[] right = hasher.node(hasher.node(l.get(4), l.get(5)), l.get(6));
        Fixtures.Built built = Fixtures.build(l);
        assertArrayEquals(hasher.node(left, right), built.root());
        // The promoted leaf 6 is stored at level 0 and again at level 1 index 3.
        assertArrayEquals(l.get(6), built.nodes().nodes.get(new NodeRef(1, 3)));
    }

    @Test
    void builderCannotBeReused() {
        TreeBuilder builder = new TreeBuilder(hasher, (level, index, hash) -> {
        });
        builder.addLeaf(new byte[32]);
        builder.finish();
        assertThrows(IllegalStateException.class, () -> builder.addLeaf(new byte[32]));
        assertThrows(IllegalStateException.class, builder::finish);
    }

    @Test
    void wrongLeafLengthIsRejected() {
        TreeBuilder builder = new TreeBuilder(hasher, (level, index, hash) -> {
        });
        assertThrows(IllegalArgumentException.class, () -> builder.addLeaf(new byte[31]));
    }

    @Test
    void shapeArithmeticDoesNotOverflow() {
        assertEquals(0, TreeShape.height(1));
        assertEquals(1, TreeShape.height(2));
        assertEquals(2, TreeShape.height(3));
        assertEquals(10, TreeShape.height(1000));
        assertEquals(31, TreeShape.height(Integer.MAX_VALUE));
        assertEquals(1, TreeShape.levelSize(Integer.MAX_VALUE, 31));
        assertEquals(500, TreeShape.levelSize(1000, 1));
        assertEquals(4, TreeShape.levelSize(7, 1));
        assertThrows(IllegalArgumentException.class, () -> TreeShape.height(0));
    }
}

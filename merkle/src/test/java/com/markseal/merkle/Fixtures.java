package com.markseal.merkle;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Test helpers: synthetic records, an in-memory node store and a naive reference tree. */
final class Fixtures {

    private Fixtures() {
    }

    /** Collects every node a {@link TreeBuilder} emits, keyed by (level, index). */
    static final class MemoryNodes implements NodeSink {
        final Map<NodeRef, byte[]> nodes = new HashMap<>();

        @Override
        public void accept(int level, int index, byte[] hash) {
            byte[] previous = nodes.put(new NodeRef(level, index), hash);
            if (previous != null) {
                throw new AssertionError("node emitted twice: " + level + "/" + index);
            }
        }

        MismatchLocator.NodeSource source() {
            return (level, indexes) -> {
                Map<Integer, byte[]> out = new HashMap<>();
                for (int index : indexes) {
                    byte[] hash = nodes.get(new NodeRef(level, index));
                    if (hash != null) {
                        out.put(index, hash);
                    }
                }
                return out;
            };
        }
    }

    record Built(byte[] root, MemoryNodes nodes) {
    }

    static Built build(List<byte[]> leaves) {
        MemoryNodes nodes = new MemoryNodes();
        TreeBuilder builder = new TreeBuilder(new Sha256Hasher(), nodes);
        leaves.forEach(builder::addLeaf);
        return new Built(builder.finish(), nodes);
    }

    /** Level-by-level reference: pair nodes left to right, promote a final unpaired node. */
    static List<List<byte[]>> referenceLevels(List<byte[]> leaves) {
        Sha256Hasher hasher = new Sha256Hasher();
        List<List<byte[]>> levels = new ArrayList<>();
        levels.add(leaves);
        List<byte[]> current = leaves;
        while (current.size() > 1) {
            List<byte[]> next = new ArrayList<>();
            for (int i = 0; i < current.size(); i += 2) {
                next.add(i + 1 < current.size() ? hasher.node(current.get(i), current.get(i + 1)) : current.get(i));
            }
            levels.add(next);
            current = next;
        }
        return levels;
    }

    static MarkRecord record(int i, Random random) {
        String studentId = String.format("S%05d", i / 5);
        String subject = "SUB" + (100 + i % 5);
        String term = "2026-T" + (1 + random.nextInt(3));
        return new MarkRecord(
                studentId + ":" + term + ":" + subject,
                studentId,
                "Student " + i,
                term,
                subject,
                "Subject " + subject,
                mark(random.nextInt(10_001)),
                "100.00",
                "40.00");
    }

    static String mark(int hundredths) {
        return (hundredths / 100) + "." + String.format("%02d", hundredths % 100);
    }

    static byte[] salt(Random random) {
        byte[] salt = new byte[MerkleAlgorithm.SALT_LENGTH];
        random.nextBytes(salt);
        return salt;
    }

    static List<byte[]> randomLeaves(int count, Random random) {
        Sha256Hasher hasher = new Sha256Hasher();
        List<byte[]> leaves = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            leaves.add(hasher.leaf(salt(random), record(i, random)));
        }
        return leaves;
    }
}

package com.markseal.merkle;

/**
 * Receives every node of a tree as it is built, so the caller can store nodes in batches.
 * The hash array must not be modified.
 */
@FunctionalInterface
public interface NodeSink {

    void accept(int level, int index, byte[] hash);
}

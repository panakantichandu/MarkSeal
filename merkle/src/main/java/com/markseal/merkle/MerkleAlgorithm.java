package com.markseal.merkle;

/**
 * Constants of the MS1-SHA256 sealing algorithm.
 *
 * <pre>
 * leaf = SHA-256(0x00 || salt(16 bytes) || canonicalRecord)
 * node = SHA-256(0x01 || left || right)
 * </pre>
 *
 * An unpaired node at the end of a level is promoted to the next level unchanged.
 */
public final class MerkleAlgorithm {

    /** Identifier written into every published statement. */
    public static final String ID = "MS1-SHA256";

    public static final int HASH_LENGTH = 32;
    public static final int SALT_LENGTH = 16;

    static final byte LEAF_PREFIX = 0x00;
    static final byte NODE_PREFIX = 0x01;

    private MerkleAlgorithm() {
    }
}

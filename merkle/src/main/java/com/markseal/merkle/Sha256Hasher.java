package com.markseal.merkle;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;

/**
 * Computes MS1 leaf and node hashes. Holds one {@link MessageDigest}, so an instance is
 * <b>not</b> thread-safe: create one per thread or per operation.
 */
public final class Sha256Hasher {

    private final MessageDigest digest;

    public Sha256Hasher() {
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every Java platform", e);
        }
    }

    /** Creates a fresh random salt. Marks are easy to guess, so every record needs one. */
    public static byte[] newSalt(SecureRandom random) {
        byte[] salt = new byte[MerkleAlgorithm.SALT_LENGTH];
        random.nextBytes(salt);
        return salt;
    }

    /** {@code SHA-256(0x00 || salt || record.canonicalBytes())}. */
    public byte[] leaf(byte[] salt, MarkRecord record) {
        return leaf(salt, record.canonicalBytes());
    }

    /** {@code SHA-256(0x00 || salt || canonicalRecord)}. */
    public byte[] leaf(byte[] salt, byte[] canonicalRecord) {
        requireLength("salt", salt, MerkleAlgorithm.SALT_LENGTH);
        digest.update(MerkleAlgorithm.LEAF_PREFIX);
        digest.update(salt);
        digest.update(canonicalRecord);
        return digest.digest();
    }

    /** {@code SHA-256(0x01 || left || right)}. */
    public byte[] node(byte[] left, byte[] right) {
        requireLength("left", left, MerkleAlgorithm.HASH_LENGTH);
        requireLength("right", right, MerkleAlgorithm.HASH_LENGTH);
        digest.update(MerkleAlgorithm.NODE_PREFIX);
        digest.update(left);
        digest.update(right);
        return digest.digest();
    }

    static void requireLength(String name, byte[] value, int length) {
        if (value == null || value.length != length) {
            throw new IllegalArgumentException(name + " must be " + length + " bytes");
        }
    }
}

package com.markseal.verify;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A 128-bit random token, written as 22 base64url characters. Only its SHA-256 hash is stored.
 * A slow password hash is not needed: with 128 random bits there is nothing to guess.
 */
final class VerificationToken {

    static final int BYTES = 16;
    private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9_-]{22}");
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private VerificationToken() {
    }

    static String generate(SecureRandom random) {
        byte[] bytes = new byte[BYTES];
        random.nextBytes(bytes);
        return ENCODER.encodeToString(bytes);
    }

    /** The stored hash of a well-formed token, or empty for anything else. */
    static Optional<byte[]> hash(String token) {
        if (token == null || !FORMAT.matcher(token).matches()) {
            return Optional.empty();
        }
        byte[] bytes = DECODER.decode(token);
        if (!ENCODER.encodeToString(bytes).equals(token)) {
            return Optional.empty(); // non-canonical encoding of the last character
        }
        return Optional.of(sha256(bytes));
    }

    static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] hashOfGenerated(String token) {
        return sha256(DECODER.decode(token));
    }
}

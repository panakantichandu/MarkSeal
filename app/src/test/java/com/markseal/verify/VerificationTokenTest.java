package com.markseal.verify;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class VerificationTokenTest {

    @Test
    void tokensAre128RandomBitsIn22UrlSafeCharacters() {
        SecureRandom random = new SecureRandom();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            String token = VerificationToken.generate(random);
            assertTrue(token.matches("[A-Za-z0-9_-]{22}"), token);
            assertEquals(16, Base64.getUrlDecoder().decode(token).length);
            assertTrue(seen.add(token));
            assertArrayEquals(VerificationToken.hashOfGenerated(token), VerificationToken.hash(token).orElseThrow());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "abc", "AAAAAAAAAAAAAAAAAAAAAAA", "AAAAAAAAAAAAAAAAAAAA+/", "AAAAAAAAAAAAAAAAAAAA==",
            "AAAAAAAAAAAAAAAAAAAAAB" /* non-canonical: last character carries unused bits */})
    void malformedTokensHaveNoHash(String token) {
        assertTrue(VerificationToken.hash(token).isEmpty());
    }

    @Test
    void nullHasNoHash() {
        assertTrue(VerificationToken.hash(null).isEmpty());
    }
}

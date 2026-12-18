package com.markseal.merkle;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CanonicalEncodingTest {

    private static final HexFormat HEX = HexFormat.of();

    // Computed independently with printf | xxd | sha256sum in Git Bash, not with this code.
    private static final String ANCHOR_LEAF_A = "84c2d9cce41d3522d421fea323b8ddce6714a99ff27347555557b644fc91116d";
    private static final String ANCHOR_LEAF_B = "0688416563e4d1d449ae7396ebc27f8bbab42ef2d36bf00b9388eddce79bb51c";
    private static final String ANCHOR_NODE_AB = "feb78bb8b22e0ba3e25aa6648a6ea3f3458734876429a5fb49793d0ba0d5c4dd";

    private final Sha256Hasher hasher = new Sha256Hasher();

    @Test
    void leafAndNodeHashesMatchIndependentlyComputedValues() {
        MarkRecord a = TestVectors.records().get(0);
        MarkRecord b = TestVectors.records().get(1);
        byte[] leafA = hasher.leaf(TestVectors.salt(0), a);
        byte[] leafB = hasher.leaf(TestVectors.salt(1), b);

        assertEquals(ANCHOR_LEAF_A, HEX.formatHex(leafA));
        assertEquals(ANCHOR_LEAF_B, HEX.formatHex(leafB));
        assertEquals(ANCHOR_NODE_AB, HEX.formatHex(hasher.node(leafA, leafB)));
    }

    @Test
    void encodingIsLengthPrefixedUtf8InFixedOrder() {
        MarkRecord r = new MarkRecord("R", "S", "é", "T", "C", "N", "1.00", "2.00", "0.50");
        byte[] expected = HEX.parseHex(
                "00000001" + "52"            // R
                + "00000001" + "53"          // S
                + "00000002" + "c3a9"        // é is two UTF-8 bytes
                + "00000001" + "54"          // T
                + "00000001" + "43"          // C
                + "00000001" + "4e"          // N
                + "00000004" + "312e3030"    // 1.00
                + "00000004" + "322e3030"    // 2.00
                + "00000004" + "302e3530");  // 0.50
        assertArrayEquals(expected, r.canonicalBytes());
    }

    @Test
    void fieldBoundariesCannotBeShifted() {
        MarkRecord one = new MarkRecord("ab", "c", "n", "t", "s", "x", "1.00", "2.00", "1.00");
        MarkRecord two = new MarkRecord("a", "bc", "n", "t", "s", "x", "1.00", "2.00", "1.00");
        assertFalse(java.util.Arrays.equals(one.canonicalBytes(), two.canonicalBytes()));
    }

    @Test
    void leafAndNodeDomainsAreSeparated() {
        // A 64-byte "record" that equals two child hashes must not hash like a node.
        byte[] left = new byte[32];
        byte[] right = new byte[32];
        byte[] concatenated = new byte[64];
        assertFalse(java.util.Arrays.equals(hasher.node(left, right), hasher.leaf(new byte[16], concatenated)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"87", "87.5", "87.000", "087.00", "-1.00", "+1.00", "1e2", "10000.00", " 87.00", "87.00 ", "8,7.00", "", "٣.٠٠"})
    void nonCanonicalMarksAreRejected(String mark) {
        assertThrows(IllegalArgumentException.class,
                () -> new MarkRecord("R", "S", "N", "T", "C", "X", mark, "100.00", "40.00"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.00", "0.05", "9.99", "40.00", "100.00", "9999.99"})
    void canonicalMarksAreAccepted(String mark) {
        new MarkRecord("R", "S", "N", "T", "C", "X", mark, "9999.99", "40.00");
    }

    @Test
    void blankAndNullFieldsAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new MarkRecord(" ", "S", "N", "T", "C", "X", "1.00", "2.00", "1.00"));
        assertThrows(NullPointerException.class,
                () -> new MarkRecord("R", null, "N", "T", "C", "X", "1.00", "2.00", "1.00"));
    }

    @Test
    void unpairedSurrogateIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new MarkRecord("R", "S", "bad\uD800name", "T", "C", "X", "1.00", "2.00", "1.00"));
    }

    @Test
    void wrongSaltOrHashLengthIsRejected() {
        byte[] canonical = TestVectors.records().get(0).canonicalBytes();
        assertThrows(IllegalArgumentException.class, () -> hasher.leaf(new byte[15], canonical));
        assertThrows(IllegalArgumentException.class, () -> hasher.leaf(new byte[17], canonical));
        assertThrows(IllegalArgumentException.class, () -> hasher.node(new byte[31], new byte[32]));
    }
}

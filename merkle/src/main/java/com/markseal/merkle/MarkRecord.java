package com.markseal.merkle;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * One sealed result row: one student, one subject, one term.
 *
 * <p>The canonical encoding is the fields below, in this order, each written as a 4-byte
 * big-endian length followed by its UTF-8 bytes. Marks are decimal strings with exactly two
 * fraction digits and no leading zeros (for example {@code "87.00"}), so the same mark always
 * has the same bytes in Java and in the browser.
 */
public record MarkRecord(
        String recordId,
        String studentId,
        String studentName,
        String term,
        String subjectCode,
        String subjectName,
        String marks,
        String maxMarks,
        String passMarks) {

    /** 0.00 to 9999.99, exactly two decimals, no sign, no leading zeros. */
    private static final Pattern MARK = Pattern.compile("(0|[1-9][0-9]{0,3})\\.[0-9]{2}");

    public MarkRecord {
        requireText("recordId", recordId);
        requireText("studentId", studentId);
        requireText("studentName", studentName);
        requireText("term", term);
        requireText("subjectCode", subjectCode);
        requireText("subjectName", subjectName);
        requireMark("marks", marks);
        requireMark("maxMarks", maxMarks);
        requireMark("passMarks", passMarks);
    }

    /** Returns true if {@code value} is a mark in canonical form, such as {@code "87.00"}. */
    public static boolean isCanonicalMark(String value) {
        return value != null && MARK.matcher(value).matches();
    }

    /** The length-prefixed UTF-8 encoding that is hashed into the leaf. */
    public byte[] canonicalBytes() {
        byte[][] fields = {
                utf8(recordId), utf8(studentId), utf8(studentName), utf8(term),
                utf8(subjectCode), utf8(subjectName), utf8(marks), utf8(maxMarks), utf8(passMarks)
        };
        int size = 0;
        for (byte[] field : fields) {
            size += Integer.BYTES + field.length;
        }
        ByteBuffer out = ByteBuffer.allocate(size); // big-endian by default
        for (byte[] field : fields) {
            out.putInt(field.length).put(field);
        }
        return out.array();
    }

    private static void requireText(String name, String value) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        // String.getBytes would silently replace a lone surrogate with '?', and the browser's
        // TextEncoder would replace it with U+FFFD; reject it so both sides hash the same bytes.
        utf8(value);
    }

    private static void requireMark(String name, String value) {
        Objects.requireNonNull(value, name);
        if (!isCanonicalMark(value)) {
            throw new IllegalArgumentException(name + " must look like 87.00 (0.00 to 9999.99)");
        }
    }

    private static byte[] utf8(String value) {
        CharsetEncoder encoder = StandardCharsets.UTF_8.newEncoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            ByteBuffer encoded = encoder.encode(CharBuffer.wrap(value));
            byte[] bytes = new byte[encoded.remaining()];
            encoded.get(bytes);
            return bytes;
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException("text is not valid Unicode (unpaired surrogate)", e);
        }
    }
}

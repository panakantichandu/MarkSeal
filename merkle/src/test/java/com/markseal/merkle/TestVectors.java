package com.markseal.merkle;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * Shared Java/browser test vectors. The committed file is checked by {@code TestVectorsTest}
 * (Java) and {@code merkle.test.mjs} (browser code under Node.js).
 *
 * <p>To regenerate after a deliberate algorithm change, run {@link #main} from the merkle module
 * directory and review the diff.
 */
final class TestVectors {

    static final Path FILE = Path.of("src/test/resources/test-vectors/ms1-vectors.json");
    static final int[] TREE_SIZES = {1, 2, 3, 7, 8};
    private static final HexFormat HEX = HexFormat.of();

    private TestVectors() {
    }

    static List<MarkRecord> records() {
        return List.of(
                new MarkRecord("S0001:2026-T1:CS101", "S0001", "Asha Rao", "2026-T1", "CS101", "Programming", "87.00", "100.00", "40.00"),
                new MarkRecord("S0002:2026-T1:CS101", "S0002", "Zoë Ñúñez", "2026-T1", "CS101", "Programming", "39.50", "100.00", "40.00"),
                new MarkRecord("S0003:2026-T1:CS101", "S0003", "李华", "2026-T1", "CS101", "Programming", "0.00", "100.00", "40.00"),
                new MarkRecord("S0004:2026-T1:CS101", "S0004", "Kofi \"KB\" Boateng", "2026-T1", "CS101", "Programming", "100.00", "100.00", "40.00"),
                new MarkRecord("S0005:2026-T1:CS101", "S0005", "Emoji 🙂 Test", "2026-T1", "CS101", "Programming", "40.00", "100.00", "40.00"),
                new MarkRecord("S0006:2026-T1:MA102", "S0006", "Ola Nordmann", "2026-T1", "MA102", "Linear Algebra", "9999.99", "9999.99", "4000.00"),
                new MarkRecord("S0007:2026-T1:MA102", "S0007", "O'Brien, Sam", "2026-T1", "MA102", "Linear Algebra", "12.34", "50.00", "20.00"),
                new MarkRecord("S0008:2026-T1:MA102", "S0008", "Back\\slash Name", "2026-T1", "MA102", "Linear Algebra", "49.99", "50.00", "20.00"));
    }

    /** Fixed, deliberately non-random salts so the file is reproducible. */
    static byte[] salt(int recordIndex) {
        byte[] salt = new byte[MerkleAlgorithm.SALT_LENGTH];
        for (int j = 0; j < salt.length; j++) {
            salt[j] = (byte) (recordIndex == 1 ? 0xF0 + j : recordIndex * 17 + j);
        }
        return salt;
    }

    static String generate() {
        Sha256Hasher hasher = new Sha256Hasher();
        List<MarkRecord> records = records();
        List<byte[]> leaves = new ArrayList<>();
        StringBuilder json = new StringBuilder();
        json.append("{\n  \"algorithm\": \"").append(MerkleAlgorithm.ID).append("\",\n  \"records\": [\n");
        for (int i = 0; i < records.size(); i++) {
            MarkRecord r = records.get(i);
            byte[] canonical = r.canonicalBytes();
            byte[] leaf = hasher.leaf(salt(i), canonical);
            leaves.add(leaf);
            json.append("    {")
                    .append(field("recordId", r.recordId())).append(", ")
                    .append(field("studentId", r.studentId())).append(", ")
                    .append(field("studentName", r.studentName())).append(", ")
                    .append(field("term", r.term())).append(", ")
                    .append(field("subjectCode", r.subjectCode())).append(", ")
                    .append(field("subjectName", r.subjectName())).append(", ")
                    .append(field("marks", r.marks())).append(", ")
                    .append(field("maxMarks", r.maxMarks())).append(", ")
                    .append(field("passMarks", r.passMarks())).append(",\n      ")
                    .append(field("salt", HEX.formatHex(salt(i)))).append(",\n      ")
                    .append(field("canonical", HEX.formatHex(canonical))).append(",\n      ")
                    .append(field("leaf", HEX.formatHex(leaf)))
                    .append("}").append(i + 1 < records.size() ? ",\n" : "\n");
        }
        json.append("  ],\n  \"trees\": [\n");
        for (int t = 0; t < TREE_SIZES.length; t++) {
            int n = TREE_SIZES[t];
            Fixtures.Built built = Fixtures.build(leaves.subList(0, n));
            json.append("    {\"leafCount\": ").append(n).append(", ")
                    .append(field("root", HEX.formatHex(built.root()))).append(", \"proofs\": [\n");
            for (int i = 0; i < n; i++) {
                MerkleProof proof = MerkleProof.assemble(i, n, built.nodes().nodes::get);
                json.append("      {\"leafIndex\": ").append(i).append(", \"siblings\": [");
                List<byte[]> siblings = proof.siblings();
                for (int s = 0; s < siblings.size(); s++) {
                    json.append(s == 0 ? "" : ", ").append('"').append(HEX.formatHex(siblings.get(s))).append('"');
                }
                json.append("]}").append(i + 1 < n ? ",\n" : "\n");
            }
            json.append("    ]}").append(t + 1 < TREE_SIZES.length ? ",\n" : "\n");
        }
        json.append("  ]\n}\n");
        return json.toString();
    }

    private static String field(String name, String value) {
        StringBuilder out = new StringBuilder().append('"').append(name).append("\": \"");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }

    public static void main(String[] args) throws IOException {
        Files.createDirectories(FILE.getParent());
        Files.writeString(FILE, generate(), StandardCharsets.UTF_8);
        System.out.println("wrote " + FILE.toAbsolutePath());
    }
}

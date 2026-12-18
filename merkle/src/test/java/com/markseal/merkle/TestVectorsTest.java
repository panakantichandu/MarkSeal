package com.markseal.merkle;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;

class TestVectorsTest {

    @Test
    void committedVectorsMatchJavaImplementation() throws IOException {
        String committed = Files.readString(TestVectors.FILE, StandardCharsets.UTF_8).replace("\r\n", "\n");
        assertEquals(TestVectors.generate(), committed,
                "Java output differs from the shared vectors; regenerate only after a deliberate algorithm change");
    }
}

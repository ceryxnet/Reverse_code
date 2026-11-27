package com.enterprise.discovery.common.checkpoint;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Sha256Test {
    @TempDir
    Path tempDir;

    @Test
    void hashesFileInStreamingModeAndDetectsChanges() throws Exception {
        Path file = tempDir.resolve("sample.java");
        Files.writeString(file, "class A {}", StandardCharsets.UTF_8);
        String first = Sha256.hash(file);
        Files.writeString(file, "class A { void run() {} }", StandardCharsets.UTF_8);
        String second = Sha256.hash(file);
        assertEquals(64, first.length());
        assertNotEquals(first, second);
    }
}

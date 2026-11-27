package com.enterprise.discovery.rag;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

public final class StructuralChunker {
    public List<StructuralChunk> chunkJavaMethod(String sourceFile, String methodName,
                                                 int startLine, int endLine,
                                                 String methodSource) {
        String sha = sha256(sourceFile + "|" + methodName + "|" + methodSource);
        return List.of(new StructuralChunk(
                sha, sourceFile, "JAVA_METHOD", methodName,
                startLine, endLine, methodSource, sha));
    }

    public List<StructuralChunk> chunkDb2Procedure(String sourceFile, String procedureName,
                                                   int startLine, int endLine,
                                                   String procedureSource) {
        String sha = sha256(sourceFile + "|" + procedureName + "|" + procedureSource);
        return List.of(new StructuralChunk(
                sha, sourceFile, "DB2_PROCEDURE", procedureName,
                startLine, endLine, procedureSource, sha));
    }

    public static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder();
            for (byte item : digest) result.append(String.format("%02x", item & 0xff));
            return result.toString();
        } catch (Exception exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }
}

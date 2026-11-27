package com.enterprise.discovery.ai;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

public final class AiPromptKey {
    private AiPromptKey() {
    }

    public static String sha256(String modelName, String systemPrompt,
                                String userPrompt) {
        return sha256(modelName + "\n" + systemPrompt + "\n" + userPrompt);
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte item : digest) {
                hex.append(String.format("%02x", item & 0xff));
            }
            return hex.toString();
        } catch (Exception exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }
}

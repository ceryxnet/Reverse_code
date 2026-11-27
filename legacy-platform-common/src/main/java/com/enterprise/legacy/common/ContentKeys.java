package com.enterprise.legacy.common;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

public final class ContentKeys {
    private ContentKeys() {
    }

    public static String sha256(String content) {
        if (content == null) {
            throw new IllegalArgumentException("content must not be null");
        }
        return sha256Bytes(content.getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256Bytes(byte[] content) {
        if (content == null) {
            throw new IllegalArgumentException("content must not be null");
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(content);
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                hex.append(Character.forDigit((value >>> 4) & 0xf, 16));
                hex.append(Character.forDigit(value & 0xf, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}

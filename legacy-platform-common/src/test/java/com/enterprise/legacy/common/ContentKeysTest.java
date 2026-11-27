package com.enterprise.legacy.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class ContentKeysTest {
    @Test
    void sha256MatchesKnownDigest() {
        assertEquals(
                "ba7816bf8f01cfea414140de5dae2223"
                        + "b00361a396177a9cb410ff61f20015ad",
                ContentKeys.sha256("abc"));
    }

    @Test
    void sha256RejectsNullInput() {
        assertThrows(IllegalArgumentException.class, () -> ContentKeys.sha256(null));
        assertThrows(IllegalArgumentException.class, () -> ContentKeys.sha256Bytes(null));
    }
}

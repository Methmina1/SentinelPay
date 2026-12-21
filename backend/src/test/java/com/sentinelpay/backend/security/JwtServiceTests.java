package com.sentinelpay.backend.security;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JwtServiceTests {

    @Test
    void blankSecretIsRejected() {
        assertThrows(IllegalStateException.class, () -> new JwtService("", 3600));
        assertThrows(IllegalStateException.class, () -> new JwtService("   ", 3600));
    }

    @Test
    void secretShorterThan32BytesIsRejected() {
        assertThrows(IllegalStateException.class, () -> new JwtService("too-short-secret", 3600));
    }

    @Test
    void validSecretAndExpirationAreAccepted() {
        assertDoesNotThrow(() -> new JwtService("a-valid-test-signing-secret-with-32-bytes", 3600));
        assertThrows(IllegalStateException.class,
                () -> new JwtService("a-valid-test-signing-secret-with-32-bytes", 0));
    }
}

package com.citywalk.platform.common.auth;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PasswordHasherTest {

    @Test
    void samePasswordGeneratesDifferentSaltedHashes() {
        String h1 = PasswordHasher.hash("citywalk123");
        String h2 = PasswordHasher.hash("citywalk123");

        assertThat(h1).isNotEqualTo(h2);
        assertThat(h1).startsWith("pbkdf2$65536$");
        assertThat(PasswordHasher.matches("citywalk123", h1)).isTrue();
        assertThat(PasswordHasher.matches("citywalk123", h2)).isTrue();
    }

    @Test
    void wrongOrMalformedHashFails() {
        String hashed = PasswordHasher.hash("secret-pass");

        assertThat(PasswordHasher.matches("wrong-pass", hashed)).isFalse();
        assertThat(PasswordHasher.matches("secret-pass", null)).isFalse();
        assertThat(PasswordHasher.matches("secret-pass", "bad-format")).isFalse();
        assertThat(PasswordHasher.matches("secret-pass", "pbkdf2$0$abc$def")).isFalse();
    }
}

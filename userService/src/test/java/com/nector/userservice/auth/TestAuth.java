package com.nector.userservice.auth;

import java.time.Duration;

/** Settings for tests. */
final class TestAuth {

    static final String SECRET = "test-signing-key-test-signing-key-0123456789";
    static final String ORIGIN = "https://app.example.test";

    private TestAuth() {
    }

    static AuthSettings settings() {
        return settings(Duration.ofMinutes(10), SECRET);
    }

    static AuthSettings settings(Duration accessTtl, String secret) {
        return new AuthSettings(secret, "nayla-ims", "nayla-ims-api", accessTtl, Duration.ofSeconds(30),
                Duration.ofSeconds(10), "ims_rt", true, "Lax", "", ORIGIN + ",http://localhost:4200");
    }
}

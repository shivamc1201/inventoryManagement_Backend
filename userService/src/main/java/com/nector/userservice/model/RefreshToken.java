package com.nector.userservice.model;

import jakarta.persistence.*;
import lombok.Data;

import java.time.Instant;

/**
 * One refresh token of a login session. Only a hash of the token is kept. Each use replaces it with a new one; the
 * tokens of one login share a family, so reuse of an old token can end the whole login.
 */
@Entity
@Table(name = "auth_refresh_token")
@Data
public class RefreshToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** The user_sessions row this token belongs to. */
    @Column(nullable = false)
    private Long sessionId;

    /** SHA-256 of the token, in hex. */
    @Column(nullable = false, length = 64, unique = true)
    private String tokenHash;

    @Column(nullable = false, length = 64)
    private String familyId;

    @Column(nullable = false)
    private Instant issuedAt;

    @Column(nullable = false)
    private Instant expiresAt;

    /** When this token was exchanged for the next one. */
    private Instant lastUsedAt;

    private Instant revokedAt;

    @Column(length = 30)
    private String revokeReason;

    /** The token that replaced this one. */
    private Long replacedById;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;
}

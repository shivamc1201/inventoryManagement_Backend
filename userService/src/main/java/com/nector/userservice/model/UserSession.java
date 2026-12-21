package com.nector.userservice.model;

import com.nector.userservice.auth.AccountType;
import jakarta.persistence.*;
import lombok.Data;
import java.time.Instant;

@Entity
@Table(name = "user_sessions")
@Data
public class UserSession {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** A users.id or a sales_persons.id, told apart by {@link #accountType}. */
    @Column(nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private AccountType accountType;

    /** The id of the refresh-token family of this login. Not a credential: tokens are kept, hashed, in auth_refresh_token. */
    @Column(nullable = false)
    private String sessionToken;

    private String deviceInfo;
    private String ipAddress;

    @Column(length = 30)
    private String appVersion;

    @Column(nullable = false)
    private Instant loginTime;

    private Instant lastActivity;
    private Instant expiresAt;
    private Instant endedAt;

    @Column(length = 30)
    private String endReason;

    @Column(nullable = false)
    private boolean active = true;
}

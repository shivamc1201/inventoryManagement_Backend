package com.nector.userservice.repository;

import com.nector.userservice.auth.AccountType;
import com.nector.userservice.model.RefreshToken;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;

@Repository
public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {

    Optional<RefreshToken> findByTokenHash(String tokenHash);

    /** Locks the row, so two requests that present the same token take turns. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM RefreshToken t WHERE t.tokenHash = :hash")
    Optional<RefreshToken> lockByTokenHash(@Param("hash") String hash);

    @Transactional
    @Modifying
    @Query("UPDATE RefreshToken t SET t.revokedAt = :now, t.revokeReason = :reason, t.updatedAt = :now "
            + "WHERE t.sessionId = :sessionId AND t.revokedAt IS NULL")
    int revokeForSession(@Param("sessionId") Long sessionId, @Param("reason") String reason, @Param("now") Instant now);

    @Transactional
    @Modifying
    @Query("UPDATE RefreshToken t SET t.revokedAt = :now, t.revokeReason = :reason, t.updatedAt = :now "
            + "WHERE t.revokedAt IS NULL AND t.sessionId IN (SELECT s.id FROM UserSession s "
            + "WHERE s.accountType = :accountType AND s.userId = :accountId AND s.active = true)")
    int revokeForAccount(@Param("accountType") AccountType accountType, @Param("accountId") Long accountId,
                         @Param("reason") String reason, @Param("now") Instant now);

    @Transactional
    @Modifying
    @Query("DELETE FROM RefreshToken t WHERE t.expiresAt < :before")
    int deleteExpiredBefore(@Param("before") Instant before);
}

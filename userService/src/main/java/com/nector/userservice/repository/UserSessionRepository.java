package com.nector.userservice.repository;

import com.nector.userservice.auth.AccountType;
import com.nector.userservice.model.UserSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;

@Repository
public interface UserSessionRepository extends JpaRepository<UserSession, Long> {

    Optional<UserSession> findBySessionTokenAndActiveTrue(String sessionToken);

    boolean existsByAccountTypeAndUserIdAndActiveTrue(AccountType accountType, Long userId);

    java.util.List<UserSession> findByAccountTypeAndUserIdAndActiveTrueOrderByLoginTimeDesc(AccountType accountType,
                                                                                            Long userId);

    @Transactional
    @Modifying
    @Query("UPDATE UserSession s SET s.lastActivity = :now WHERE s.id = :id")
    void touch(@Param("id") Long id, @Param("now") Instant now);

    @Transactional
    @Modifying
    @Query("UPDATE UserSession s SET s.active = false, s.endedAt = :now, s.endReason = :reason "
            + "WHERE s.id = :id AND s.active = true")
    void end(@Param("id") Long id, @Param("reason") String reason, @Param("now") Instant now);

    @Transactional
    @Modifying
    @Query("UPDATE UserSession s SET s.active = false, s.endedAt = :now, s.endReason = :reason "
            + "WHERE s.accountType = :accountType AND s.userId = :userId AND s.active = true")
    int endAll(@Param("accountType") AccountType accountType, @Param("userId") Long userId,
               @Param("reason") String reason, @Param("now") Instant now);

    @Query("SELECT s FROM UserSession s WHERE s.active = true AND s.accountType IS NOT NULL AND ("
            + "s.expiresAt < :now OR (s.accountType = com.nector.userservice.auth.AccountType.USER AND s.lastActivity < :staffCutoff) "
            + "OR (s.accountType = com.nector.userservice.auth.AccountType.SALESPERSON AND s.lastActivity < :salesCutoff))")
    java.util.List<UserSession> findExpired(@Param("now") Instant now, @Param("staffCutoff") Instant staffCutoff,
                                            @Param("salesCutoff") Instant salesCutoff);
}

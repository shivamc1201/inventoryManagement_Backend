package com.nector.userservice.auth;

import com.nector.userservice.audit.AuditEvent;
import com.nector.userservice.audit.AuditService;
import com.nector.userservice.common.UserStatus;
import com.nector.userservice.model.RefreshToken;
import com.nector.userservice.model.User;
import com.nector.userservice.model.UserSession;
import com.nector.userservice.repository.RefreshTokenRepository;
import com.nector.userservice.repository.SalesPersonRepository;
import com.nector.userservice.repository.UserRepository;
import com.nector.userservice.repository.UserSessionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Sessions and tokens against in-memory stand-ins for the two tables. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SessionServiceTest {

    @Mock
    private UserSessionRepository sessions;
    @Mock
    private RefreshTokenRepository refreshTokens;
    @Mock
    private UserRepository users;
    @Mock
    private SalesPersonRepository salesPersons;
    @Mock
    private AuditService audit;

    private final Map<Long, UserSession> sessionRows = new HashMap<>();
    private final Map<String, RefreshToken> tokensByHash = new HashMap<>();
    private final AtomicLong ids = new AtomicLong(100);
    private AuthSettings settings;
    private AccessTokenService accessTokens;
    private SessionService service;

    @BeforeEach
    void setUp() {
        settings = TestAuth.settings();
        accessTokens = new AccessTokenService(settings);
        service = new SessionService(sessions, refreshTokens, accessTokens, settings, users, salesPersons, audit,
                Duration.ofHours(8), Duration.ofHours(24), Duration.ofDays(30), Duration.ofDays(90));

        when(sessions.save(any())).thenAnswer(call -> {
            UserSession session = call.getArgument(0);
            if (session.getId() == null) {
                session.setId(ids.incrementAndGet());
            }
            sessionRows.put(session.getId(), session);
            return session;
        });
        when(sessions.findById(anyLong())).thenAnswer(call -> Optional.ofNullable(sessionRows.get(call.<Long>getArgument(0))));
        org.mockito.Mockito.doAnswer(call -> {
            UserSession session = sessionRows.get(call.<Long>getArgument(0));
            if (session != null) {
                session.setActive(false);
            }
            return null;
        }).when(sessions).end(anyLong(), anyString(), any());
        when(refreshTokens.save(any())).thenAnswer(call -> {
            RefreshToken token = call.getArgument(0);
            if (token.getId() == null) {
                token.setId(ids.incrementAndGet());
            }
            tokensByHash.put(token.getTokenHash(), token);
            return token;
        });
        when(refreshTokens.lockByTokenHash(anyString())).thenAnswer(call -> Optional.ofNullable(tokensByHash.get(call.<String>getArgument(0))));
        when(refreshTokens.findByTokenHash(anyString())).thenAnswer(call -> Optional.ofNullable(tokensByHash.get(call.<String>getArgument(0))));
        org.mockito.Mockito.doAnswer(call -> {
            Long sessionId = call.getArgument(0);
            tokensByHash.values().stream().filter(t -> t.getSessionId().equals(sessionId) && t.getRevokedAt() == null)
                    .forEach(t -> t.setRevokedAt(Instant.now()));
            return 1;
        }).when(refreshTokens).revokeForSession(anyLong(), anyString(), any());
        account(UserStatus.ACTIVE);
    }

    private void account(UserStatus status) {
        User user = new User();
        user.setId(7L);
        user.setUsername("asha");
        user.setFirstName("Asha");
        user.setLastName("Rao");
        user.setRoleType("ADMIN");
        user.setStatus(status);
        when(users.findById(7L)).thenReturn(Optional.of(user));
    }

    private SessionService.IssuedTokens login() {
        return service.start(AccountType.USER, 7L, "asha", "Asha Rao", "ADMIN");
    }

    private UserSession sessionOf(SessionService.IssuedTokens issued) {
        return sessionRows.get(issued.sessionId());
    }

    // ---- login ----

    @Test
    void loginMakesASessionAnAccessTokenAndARefreshTokenAndStoresOnlyTheHash() {
        SessionService.IssuedTokens issued = login();

        assertThat(issued.accessToken().split("\\.")).hasSize(3);
        assertThat(issued.refreshToken()).hasSize(43).doesNotContain(".");
        assertThat(tokensByHash).hasSize(1).containsKey(SessionService.hash(issued.refreshToken()));
        assertThat(tokensByHash).doesNotContainKey(issued.refreshToken());
        RefreshToken stored = tokensByHash.values().iterator().next();
        assertThat(stored.getSessionId()).isEqualTo(issued.sessionId());
        assertThat(stored.getTokenHash()).isNotEqualTo(issued.refreshToken());
        assertThat(sessionOf(issued).getAccountType()).isEqualTo(AccountType.USER);
        assertThat(sessionOf(issued).getSessionToken()).isEqualTo(stored.getFamilyId());
        // A staff login lasts at most 8 hours between uses.
        assertThat(stored.getExpiresAt()).isBetween(Instant.now().plus(Duration.ofHours(7)), Instant.now().plus(Duration.ofHours(9)));
    }

    @Test
    void theRefreshTokenNeverOutlivesTheSession() {
        SessionService.IssuedTokens issued = login();
        sessionOf(issued).setExpiresAt(Instant.now().plus(Duration.ofHours(1)));
        RefreshToken stored = tokensByHash.values().iterator().next();

        SessionService.RefreshResult result = service.refresh(issued.refreshToken());

        assertThat(result.status()).isEqualTo(SessionService.RefreshStatus.OK);
        assertThat(result.tokens().refreshExpiresAt()).isBeforeOrEqualTo(sessionOf(issued).getExpiresAt());
        assertThat(stored.getReplacedById()).isNotNull();
    }

    @Test
    void loginStillWorksWhenTheSessionCannotBeStored() {
        org.mockito.Mockito.doThrow(new IllegalStateException("table is not ready")).when(sessions).save(any());

        assertThat(login()).isNull();
    }

    // ---- access token ----

    @Test
    void resolvesALiveAccessToken() {
        SessionService.IssuedTokens issued = login();

        assertThat(service.resolve(issued.accessToken())).get().satisfies(actor -> {
            assertThat(actor.username()).isEqualTo("asha");
            assertThat(actor.admin()).isTrue();
            assertThat(actor.sessionId()).isEqualTo(issued.sessionId());
        });
    }

    @Test
    void anExpiredAccessTokenResolvesToNobody() {
        SessionService.IssuedTokens issued = login();
        AccessTokenService past = new AccessTokenService(TestAuth.settings(Duration.ofMinutes(-5), TestAuth.SECRET));

        assertThat(service.resolve(past.issue(issued.sessionId(), AccountType.USER, 7L).token())).isEmpty();
    }

    @Test
    void anAccessTokenOfAnEndedSessionStopsWorkingAtOnce() {
        SessionService.IssuedTokens issued = login();
        sessionOf(issued).setActive(false);

        assertThat(service.resolve(issued.accessToken())).isEmpty();
    }

    @Test
    void anAccessTokenNamingSomeoneElsesSessionIsRefused() {
        SessionService.IssuedTokens issued = login();

        // Valid signature, but the session belongs to account 7, not 8.
        assertThat(service.resolve(accessTokens.issue(issued.sessionId(), AccountType.USER, 8L).token())).isEmpty();
        assertThat(service.resolve(accessTokens.issue(issued.sessionId(), AccountType.SALESPERSON, 7L).token())).isEmpty();
    }

    @Test
    void endsASessionPastItsMaximumAge() {
        SessionService.IssuedTokens issued = login();
        sessionOf(issued).setExpiresAt(Instant.now().minusSeconds(1));

        assertThat(service.resolve(issued.accessToken())).isEmpty();
        verify(sessions).end(eq(issued.sessionId()), eq("EXPIRED"), any());
        verify(refreshTokens).revokeForSession(eq(issued.sessionId()), eq("EXPIRED"), any());
    }

    @Test
    void endsAnIdleSession() {
        SessionService.IssuedTokens issued = login();
        sessionOf(issued).setLastActivity(Instant.now().minus(Duration.ofHours(9)));

        assertThat(service.resolve(issued.accessToken())).isEmpty();
        verify(sessions).end(eq(issued.sessionId()), eq("EXPIRED"), any());
    }

    @Test
    void endsTheSessionOfASuspendedAccount() {
        SessionService.IssuedTokens issued = login();
        account(UserStatus.SUSPENDED);

        assertThat(service.resolve(issued.accessToken())).isEmpty();
        verify(sessions).end(eq(issued.sessionId()), eq("ACCOUNT_INACTIVE"), any());
    }

    @Test
    void anOldOpaqueTokenResolvesToNobody() {
        assertThat(service.resolve("7Kx9Q2mLr0o3uYVbTeNf4dHsAaBc1Dz-Wq5Pj8Rg6Xk")).isEmpty();
        verify(sessions, never()).end(anyLong(), anyString(), any());
    }

    // ---- refresh ----

    @Test
    void refreshGivesANewPairAndRetiresTheOldRefreshToken() {
        SessionService.IssuedTokens first = login();

        SessionService.RefreshResult result = service.refresh(first.refreshToken());

        assertThat(result.status()).isEqualTo(SessionService.RefreshStatus.OK);
        assertThat(result.principal().username()).isEqualTo("asha");
        assertThat(result.tokens().refreshToken()).isNotEqualTo(first.refreshToken());
        assertThat(result.tokens().accessToken()).isNotEqualTo(first.accessToken());
        assertThat(result.tokens().sessionId()).isEqualTo(first.sessionId());
        assertThat(service.resolve(result.tokens().accessToken())).isPresent();

        RefreshToken old = tokensByHash.get(SessionService.hash(first.refreshToken()));
        RefreshToken next = tokensByHash.get(SessionService.hash(result.tokens().refreshToken()));
        assertThat(old.getReplacedById()).isEqualTo(next.getId());
        assertThat(old.getLastUsedAt()).isNotNull();
        assertThat(next.getFamilyId()).isEqualTo(old.getFamilyId());
        assertThat(next.getReplacedById()).isNull();
        assertThat(tokensByHash).hasSize(2);
    }

    @Test
    void theNewRefreshTokenCanBeRotatedAgain() {
        SessionService.IssuedTokens first = login();
        SessionService.RefreshResult second = service.refresh(first.refreshToken());

        assertThat(service.refresh(second.tokens().refreshToken()).status()).isEqualTo(SessionService.RefreshStatus.OK);
    }

    @Test
    void reusingAnOldRefreshTokenAfterTheGracePeriodEndsTheWholeLogin() {
        SessionService.IssuedTokens first = login();
        SessionService.RefreshResult second = service.refresh(first.refreshToken());
        // The exchange happened a minute ago, so this is no longer two tabs refreshing together.
        tokensByHash.get(SessionService.hash(first.refreshToken())).setLastUsedAt(Instant.now().minusSeconds(60));

        SessionService.RefreshResult replay = service.refresh(first.refreshToken());

        assertThat(replay.status()).isEqualTo(SessionService.RefreshStatus.REUSED);
        assertThat(replay.tokens()).isNull();
        assertThat(sessionOf(first).isActive()).isFalse();
        verify(sessions).end(eq(first.sessionId()), eq("REFRESH_REUSE"), any());
        // The thief gains nothing, and neither does the newest token: the login is over.
        assertThat(service.refresh(second.tokens().refreshToken()).status()).isEqualTo(SessionService.RefreshStatus.REVOKED);
        assertThat(service.resolve(second.tokens().accessToken())).isEmpty();
        // The reuse is recorded as an event of its own, after the login's.
        verify(audit, org.mockito.Mockito.atLeast(2)).record(any(AuditEvent.class));
    }

    @Test
    void twoTabsRefreshingTogetherDoNotEndTheLogin() {
        SessionService.IssuedTokens first = login();
        SessionService.RefreshResult tabA = service.refresh(first.refreshToken());
        SessionService.RefreshResult tabB = service.refresh(first.refreshToken());

        assertThat(tabA.status()).isEqualTo(SessionService.RefreshStatus.OK);
        assertThat(tabB.status()).isEqualTo(SessionService.RefreshStatus.OK);
        assertThat(tabB.tokens().refreshToken()).isNotEqualTo(tabA.tokens().refreshToken());
        assertThat(sessionOf(first).isActive()).isTrue();
        verify(sessions, never()).end(anyLong(), eq("REFRESH_REUSE"), any());
    }

    @Test
    void anExpiredRefreshTokenIsRefusedAndEndsTheLogin() {
        SessionService.IssuedTokens first = login();
        tokensByHash.values().forEach(t -> t.setExpiresAt(Instant.now().minusSeconds(1)));

        assertThat(service.refresh(first.refreshToken()).status()).isEqualTo(SessionService.RefreshStatus.EXPIRED);
        verify(sessions).end(eq(first.sessionId()), eq("EXPIRED"), any());
    }

    @Test
    void aSessionPastItsMaximumAgeCannotBeRenewed() {
        SessionService.IssuedTokens first = login();
        sessionOf(first).setExpiresAt(Instant.now().minusSeconds(5));

        assertThat(service.refresh(first.refreshToken()).status()).isEqualTo(SessionService.RefreshStatus.EXPIRED);
    }

    @Test
    void aRevokedRefreshTokenIsRefused() {
        SessionService.IssuedTokens first = login();
        tokensByHash.values().forEach(t -> t.setRevokedAt(Instant.now()));

        assertThat(service.refresh(first.refreshToken()).status()).isEqualTo(SessionService.RefreshStatus.REVOKED);
    }

    @Test
    void aRefreshTokenOfAnEndedSessionIsRefused() {
        SessionService.IssuedTokens first = login();
        sessionOf(first).setActive(false);

        assertThat(service.refresh(first.refreshToken()).status()).isEqualTo(SessionService.RefreshStatus.REVOKED);
    }

    @Test
    void aSuspendedAccountCannotRefresh() {
        SessionService.IssuedTokens first = login();
        account(UserStatus.SUSPENDED);

        assertThat(service.refresh(first.refreshToken()).status()).isEqualTo(SessionService.RefreshStatus.REVOKED);
        verify(sessions).end(eq(first.sessionId()), eq("ACCOUNT_INACTIVE"), any());
    }

    @Test
    void unknownOrMalformedRefreshTokensAreRefused() {
        assertThat(service.refresh("not-a-token").status()).isEqualTo(SessionService.RefreshStatus.INVALID);
        assertThat(service.refresh("").status()).isEqualTo(SessionService.RefreshStatus.INVALID);
        assertThat(service.refresh(null).status()).isEqualTo(SessionService.RefreshStatus.INVALID);
        assertThat(service.refresh("x".repeat(500)).status()).isEqualTo(SessionService.RefreshStatus.INVALID);
    }

    // ---- sign-out and several logins ----

    @Test
    void signingOutByRefreshTokenEndsThatLoginOnly() {
        SessionService.IssuedTokens laptop = login();
        SessionService.IssuedTokens phone = login();

        assertThat(service.endByRefreshToken(laptop.refreshToken())).isPresent();

        assertThat(service.resolve(laptop.accessToken())).isEmpty();
        assertThat(service.refresh(laptop.refreshToken()).status()).isEqualTo(SessionService.RefreshStatus.REVOKED);
        assertThat(service.resolve(phone.accessToken())).isPresent();
        assertThat(service.refresh(phone.refreshToken()).status()).isEqualTo(SessionService.RefreshStatus.OK);
    }

    @Test
    void twoLoginsHaveSeparateSessionsAndTokenFamilies() {
        SessionService.IssuedTokens laptop = login();
        SessionService.IssuedTokens phone = login();

        assertThat(laptop.sessionId()).isNotEqualTo(phone.sessionId());
        assertThat(tokensByHash.values().stream().map(RefreshToken::getFamilyId).distinct()).hasSize(2);
    }

    @Test
    void endingAnotherAccountsSessionByIdIsRefused() {
        SessionService.IssuedTokens issued = login();

        assertThat(service.endOwn(issued.sessionId(), AccountType.USER, 8L, "SESSION_REVOKED")).isFalse();
        assertThat(service.endOwn(issued.sessionId(), AccountType.SALESPERSON, 7L, "SESSION_REVOKED")).isFalse();
        assertThat(sessionOf(issued).isActive()).isTrue();
        assertThat(service.endOwn(issued.sessionId(), AccountType.USER, 7L, "SESSION_REVOKED")).isTrue();
        assertThat(sessionOf(issued).isActive()).isFalse();
    }

    @Test
    void endingAllSessionsRevokesTheRefreshTokensFirst() {
        when(sessions.endAll(any(), anyLong(), anyString(), any())).thenReturn(2);

        assertThat(service.endAll(AccountType.USER, 7L, "LOGOUT_ALL")).isEqualTo(2);

        var order = org.mockito.Mockito.inOrder(refreshTokens, sessions);
        order.verify(refreshTokens).revokeForAccount(eq(AccountType.USER), eq(7L), eq("LOGOUT_ALL"), any());
        order.verify(sessions).endAll(eq(AccountType.USER), eq(7L), eq("LOGOUT_ALL"), any());
    }
}

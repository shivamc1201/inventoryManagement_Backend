package com.nector.userservice.auth;

import com.nector.userservice.audit.ActorInfo;
import com.nector.userservice.audit.AuditContext;
import com.nector.userservice.audit.AuditEvent;
import com.nector.userservice.audit.AuditService;
import com.nector.userservice.common.UserStatus;
import com.nector.userservice.model.RefreshToken;
import com.nector.userservice.model.Role;
import com.nector.userservice.model.SalesPerson;
import com.nector.userservice.model.User;
import com.nector.userservice.model.UserSession;
import com.nector.userservice.repository.RefreshTokenRepository;
import com.nector.userservice.repository.SalesPersonRepository;
import com.nector.userservice.repository.UserRepository;
import com.nector.userservice.repository.UserSessionRepository;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Login sessions for staff and salesperson accounts. Distributors have none.
 * <p>
 * A login makes a session, a short-lived access token (a JWT that names the session) and a refresh token. The access
 * token is checked against the session on every request, so ending the session cuts access at once. The refresh token
 * is exchanged for a new pair, and each exchange replaces it.
 */
@Service
@Slf4j
public class SessionService {

    /** The request attribute that carries the tokens of a login from {@link #start} to the controller. */
    public static final String ISSUED_ATTRIBUTE = SessionService.class.getName() + ".issued";

    /** The tokens handed to a client. The refresh token is the only copy: the server keeps just its hash. */
    public record IssuedTokens(Long sessionId, String accessToken, Instant accessExpiresAt,
                               String refreshToken, Instant refreshExpiresAt) {
    }

    public enum RefreshStatus { OK, INVALID, EXPIRED, REVOKED, REUSED }

    public record RefreshResult(RefreshStatus status, IssuedTokens tokens, AuthPrincipal principal) {
        static RefreshResult of(RefreshStatus status) {
            return new RefreshResult(status, null, null);
        }
    }

    private static final Set<String> ADMIN_ROLES = Set.of("ADMIN", "SUPER_ADMIN");
    private static final Duration TOUCH_INTERVAL = Duration.ofMinutes(5);
    private static final Duration KEEP_USED_TOKENS = Duration.ofDays(7);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserSessionRepository sessions;
    private final RefreshTokenRepository refreshTokens;
    private final AccessTokenService accessTokens;
    private final AuthSettings settings;
    private final UserRepository users;
    private final SalesPersonRepository salesPersons;
    private final AuditService audit;
    private final Duration staffIdle;
    private final Duration staffMax;
    private final Duration salesIdle;
    private final Duration salesMax;

    public SessionService(UserSessionRepository sessions,
                          RefreshTokenRepository refreshTokens,
                          AccessTokenService accessTokens,
                          AuthSettings settings,
                          UserRepository users,
                          SalesPersonRepository salesPersons,
                          AuditService audit,
                          @Value("${app.security.session.staff-idle:PT8H}") Duration staffIdle,
                          @Value("${app.security.session.staff-max:PT24H}") Duration staffMax,
                          @Value("${app.security.session.sales-idle:P30D}") Duration salesIdle,
                          @Value("${app.security.session.sales-max:P90D}") Duration salesMax) {
        this.sessions = sessions;
        this.refreshTokens = refreshTokens;
        this.accessTokens = accessTokens;
        this.settings = settings;
        this.users = users;
        this.salesPersons = salesPersons;
        this.audit = audit;
        this.staffIdle = staffIdle;
        this.staffMax = staffMax;
        this.salesIdle = salesIdle;
        this.salesMax = salesMax;
    }

    private Duration idleOf(AccountType type) {
        return type == AccountType.USER ? staffIdle : salesIdle;
    }

    /**
     * Starts a session for a login that has just succeeded and returns its tokens.
     * Returns null if the session cannot be stored: signing in must keep working as it did before sessions.
     */
    @Transactional
    public IssuedTokens start(AccountType accountType, Long accountId, String username, String name, String role) {
        try {
            Instant now = Instant.now();
            String family = UUID.randomUUID().toString();
            UserSession session = new UserSession();
            session.setAccountType(accountType);
            session.setUserId(accountId);
            // Not a credential. The column predates refresh tokens and must hold some unique value.
            session.setSessionToken(family);
            session.setLoginTime(now);
            session.setLastActivity(now);
            session.setExpiresAt(now.plus(accountType == AccountType.USER ? staffMax : salesMax));
            if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
                HttpServletRequest request = attributes.getRequest();
                String ip = AuditContext.clientIp();
                session.setIpAddress(limit(ip != null ? ip : request.getRemoteAddr(), 45));
                session.setDeviceInfo(limit(request.getHeader("User-Agent"), 255));
                session.setAppVersion(limit(request.getHeader("X-App-Version"), 30));
            }
            sessions.save(session);

            Issued refresh = createRefreshToken(session, family, now);
            AccessTokenService.Issued access = accessTokens.issue(session.getId(), accountType, accountId);
            IssuedTokens issued = new IssuedTokens(session.getId(), access.token(), access.expiresAt(),
                    refresh.raw(), refresh.expiresAt());
            if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
                attributes.getRequest().setAttribute(ISSUED_ATTRIBUTE, issued);
            }
            audit.record(AuditEvent.of("AUTH.LOGIN")
                    .asActor(new ActorInfo(accountType.name(), accountId, username, name, role, session.getId()))
                    .description("Signed in" + (session.getAppVersion() != null ? " (app " + session.getAppVersion() + ")" : "")));
            return issued;
        } catch (RuntimeException e) {
            log.error("Could not create a session for {} id {}", accountType, accountId, e);
            return null;
        }
    }

    private record Issued(Long id, String raw, Instant expiresAt) {
    }

    /** Stores a new refresh token of the session. It lasts the idle time, and never past the session's maximum age. */
    private Issued createRefreshToken(UserSession session, String family, Instant now) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant expires = now.plus(idleOf(session.getAccountType()));
        if (session.getExpiresAt() != null && session.getExpiresAt().isBefore(expires)) {
            expires = session.getExpiresAt();
        }
        RefreshToken token = new RefreshToken();
        token.setSessionId(session.getId());
        token.setTokenHash(hash(raw));
        token.setFamilyId(family);
        token.setIssuedAt(now);
        token.setExpiresAt(expires);
        token.setCreatedAt(now);
        token.setUpdatedAt(now);
        refreshTokens.save(token);
        return new Issued(token.getId(), raw, expires);
    }

    /** The account an access token belongs to, if the token, the session and the account are all still good. */
    @Transactional
    public Optional<AuthPrincipal> resolve(String token) {
        AccessTokenService.Result checked = accessTokens.verify(token);
        if (checked.status() != AccessTokenService.Status.VALID) {
            return Optional.empty();
        }
        AccessTokenService.Claims claims = checked.claims();
        UserSession session = sessions.findById(claims.sessionId()).orElse(null);
        if (session == null || !session.isActive() || session.getAccountType() != claims.accountType()
                || !claims.accountId().equals(session.getUserId())) {
            return Optional.empty();
        }

        Instant now = Instant.now();
        Instant lastSeen = session.getLastActivity() != null ? session.getLastActivity() : session.getLoginTime();
        if (session.getExpiresAt() == null || now.isAfter(session.getExpiresAt())
                || now.isAfter(lastSeen.plus(idleOf(session.getAccountType())))) {
            expire(session, now);
            return Optional.empty();
        }

        Optional<AuthPrincipal> principal = load(session);
        if (principal.isEmpty()) {
            end(session.getId(), "ACCOUNT_INACTIVE");
            recordEnd("AUTH.SESSION_REVOKED", session, "Session ended: account is no longer active");
        } else if (now.isAfter(lastSeen.plus(TOUCH_INTERVAL))) {
            sessions.touch(session.getId(), now);
        }
        return principal;
    }

    private void expire(UserSession session, Instant now) {
        end(session.getId(), "EXPIRED");
        recordEnd("AUTH.SESSION_EXPIRED", session, "Session expired");
    }

    /**
     * Exchanges a refresh token for a new access token and a new refresh token. The old refresh token stops working.
     * Presenting a token that was already exchanged ends the whole login, unless it follows the exchange within the
     * grace period (two tabs refreshing together).
     */
    @Transactional
    public RefreshResult refresh(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank() || rawRefreshToken.length() > 200) {
            return RefreshResult.of(RefreshStatus.INVALID);
        }
        Instant now = Instant.now();
        RefreshToken old = refreshTokens.lockByTokenHash(hash(rawRefreshToken)).orElse(null);
        if (old == null) {
            return RefreshResult.of(RefreshStatus.INVALID);
        }
        UserSession session = sessions.findById(old.getSessionId()).orElse(null);
        if (session == null || session.getAccountType() == null) {
            return RefreshResult.of(RefreshStatus.INVALID);
        }
        if (!session.isActive() || old.getRevokedAt() != null) {
            return RefreshResult.of(RefreshStatus.REVOKED);
        }
        if (session.getExpiresAt() == null || !now.isBefore(session.getExpiresAt()) || !now.isBefore(old.getExpiresAt())) {
            expire(session, now);
            return RefreshResult.of(RefreshStatus.EXPIRED);
        }
        if (old.getReplacedById() != null) {
            Instant exchanged = old.getLastUsedAt();
            boolean justNow = exchanged != null && now.isBefore(exchanged.plus(settings.getRefreshGrace()));
            if (!justNow) {
                end(session.getId(), "REFRESH_REUSE");
                audit.record(AuditEvent.of("AUTH.REFRESH_REUSE").asActor(actorOf(session))
                        .description("A refresh token that had already been used was presented again; "
                                + "the login was ended")
                        .failed("Refresh token reuse"));
                return RefreshResult.of(RefreshStatus.REUSED);
            }
        }
        Optional<AuthPrincipal> principal = load(session);
        if (principal.isEmpty()) {
            end(session.getId(), "ACCOUNT_INACTIVE");
            recordEnd("AUTH.SESSION_REVOKED", session, "Session ended: account is no longer active");
            return RefreshResult.of(RefreshStatus.REVOKED);
        }

        Issued next = createRefreshToken(session, old.getFamilyId(), now);
        if (old.getReplacedById() == null) {
            old.setReplacedById(next.id());
            old.setLastUsedAt(now);
            old.setUpdatedAt(now);
            refreshTokens.save(old);
        }
        sessions.touch(session.getId(), now);
        AccessTokenService.Issued access = accessTokens.issue(session.getId(), session.getAccountType(), session.getUserId());
        return new RefreshResult(RefreshStatus.OK,
                new IssuedTokens(session.getId(), access.token(), access.expiresAt(), next.raw(), next.expiresAt()),
                principal.get());
    }

    private Optional<AuthPrincipal> load(UserSession session) {
        if (session.getAccountType() == AccountType.USER) {
            User user = users.findById(session.getUserId()).orElse(null);
            if (user == null || user.getStatus() != UserStatus.ACTIVE) {
                return Optional.empty();
            }
            boolean admin = ADMIN_ROLES.contains(user.getRoleType())
                    || user.getRoles().stream().map(Role::getRoleType).anyMatch(ADMIN_ROLES::contains);
            return Optional.of(new AuthPrincipal(AccountType.USER, user.getId(), user.getUsername(),
                    user.getFirstName() + " " + user.getLastName(), user.getRoleType(), admin, session.getId()));
        }
        SalesPerson person = salesPersons.findById(session.getUserId()).orElse(null);
        if (person == null || person.getStatus() != UserStatus.ACTIVE || Boolean.FALSE.equals(person.getActive())) {
            return Optional.empty();
        }
        return Optional.of(new AuthPrincipal(AccountType.SALESPERSON, person.getId(), person.getUsername(),
                person.getName(), String.valueOf(person.getRole()), false, session.getId()));
    }

    /** Ends one session and takes its refresh tokens out of use. */
    public void end(Long sessionId, String reason) {
        Instant now = Instant.now();
        refreshTokens.revokeForSession(sessionId, reason, now);
        sessions.end(sessionId, reason, now);
    }

    /** Ends every open session of the account. Returns how many there were. */
    public int endAll(AccountType accountType, Long accountId, String reason) {
        Instant now = Instant.now();
        refreshTokens.revokeForAccount(accountType, accountId, reason, now);
        int ended = sessions.endAll(accountType, accountId, reason, now);
        if (ended > 0) {
            audit.record(AuditEvent.of("AUTH.SESSION_REVOKED")
                    .entity(accountType == AccountType.USER ? "User" : "SalesPerson", accountId, null)
                    .description("Signed out " + ended + " session(s) of " + accountType + " #" + accountId + ": " + reason));
        }
        return ended;
    }

    /** Ends the login that a refresh token belongs to (sign-out when the access token has already expired). */
    @Transactional
    public Optional<UserSession> endByRefreshToken(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank() || rawRefreshToken.length() > 200) {
            return Optional.empty();
        }
        RefreshToken token = refreshTokens.findByTokenHash(hash(rawRefreshToken)).orElse(null);
        UserSession session = token == null ? null : sessions.findById(token.getSessionId()).orElse(null);
        if (session == null || !session.isActive()) {
            return Optional.empty();
        }
        end(session.getId(), "LOGOUT");
        audit.record(AuditEvent.of("AUTH.LOGOUT").asActor(actorOf(session)).description("Signed out"));
        return Optional.of(session);
    }

    /** The account's sessions that are still open, newest first. */
    public List<UserSession> activeSessions(AccountType accountType, Long accountId) {
        return sessions.findByAccountTypeAndUserIdAndActiveTrueOrderByLoginTimeDesc(accountType, accountId);
    }

    /** Ends one of the account's own sessions. False when it is not theirs or is already over. */
    public boolean endOwn(Long sessionId, AccountType accountType, Long accountId, String reason) {
        UserSession session = sessions.findById(sessionId).orElse(null);
        if (session == null || !session.isActive() || session.getAccountType() != accountType
                || !accountId.equals(session.getUserId())) {
            return false;
        }
        end(sessionId, reason);
        audit.record(AuditEvent.of("AUTH.SESSION_REVOKED")
                .entity(accountType == AccountType.USER ? "User" : "SalesPerson", accountId, null)
                .description("Signed out session #" + sessionId + ": " + reason));
        return true;
    }

    /** Ends sessions that ran past their maximum age or sat idle too long. Called on a schedule. */
    public int sweepExpired() {
        Instant now = Instant.now();
        int count = 0;
        for (UserSession session : sessions.findExpired(now, now.minus(staffIdle), now.minus(salesIdle))) {
            expire(session, now);
            count++;
        }
        refreshTokens.deleteExpiredBefore(now.minus(KEEP_USED_TOKENS));
        return count;
    }

    private void recordEnd(String eventType, UserSession session, String description) {
        audit.record(AuditEvent.of(eventType).asActor(actorOf(session)).description(description));
    }

    private ActorInfo actorOf(UserSession session) {
        try {
            if (session.getAccountType() == AccountType.USER) {
                User user = users.findById(session.getUserId()).orElse(null);
                if (user != null) {
                    return new ActorInfo("USER", user.getId(), user.getUsername(),
                            user.getFirstName() + " " + user.getLastName(), user.getRoleType(), session.getId());
                }
            } else {
                SalesPerson person = salesPersons.findById(session.getUserId()).orElse(null);
                if (person != null) {
                    return new ActorInfo("SALESPERSON", person.getId(), person.getUsername(), person.getName(),
                            String.valueOf(person.getRole()), session.getId());
                }
            }
        } catch (RuntimeException e) {
            log.warn("Could not look up the account of session {}", session.getId());
        }
        return new ActorInfo(String.valueOf(session.getAccountType()), session.getUserId(), null, null, null,
                session.getId());
    }

    public boolean hasActiveSession(AccountType accountType, Long accountId) {
        return sessions.existsByAccountTypeAndUserIdAndActiveTrue(accountType, accountId);
    }

    static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private static String limit(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}

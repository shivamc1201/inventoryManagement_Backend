package com.nector.userservice.auth;

import com.nector.userservice.audit.AuditContext;
import com.nector.userservice.model.UserSession;
import com.nector.userservice.repository.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Token renewal and session management. Sign-in and sign-out are in the login and logout controllers. */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@Slf4j
public class AuthSessionController {

    private final SessionService sessionService;
    private final AuthCookies cookies;
    private final LoginThrottle throttle;
    private final UserRepository users;

    /**
     * Exchanges a refresh token for a new access token and a new refresh token. Browsers send the token in the cookie
     * (and must show it is our page asking); the Android app sends it in the body and gets the new one in the body.
     */
    @PostMapping("/refresh")
    public ResponseEntity<?> refresh(@RequestBody(required = false) Map<String, String> body, HttpServletRequest http) {
        String ip = AuditContext.clientIp() != null ? AuditContext.clientIp() : http.getRemoteAddr();
        if (!throttle.allow("refresh", ip, 120, Duration.ofMinutes(1))) {
            throw new AccessRefusedException(429, "TOO_MANY_ATTEMPTS", "Too many requests. Try again in a minute.");
        }
        String fromBody = body == null ? null : body.get("refreshToken");
        boolean viaBody = fromBody != null && !fromBody.isBlank();
        String token = viaBody ? fromBody : cookies.read(http);
        if (!viaBody && token != null) {
            cookies.requireBrowserIntent(http);
        }
        SessionService.RefreshResult result = token == null
                ? SessionService.RefreshResult.of(SessionService.RefreshStatus.INVALID)
                : sessionService.refresh(token);
        if (result.status() != SessionService.RefreshStatus.OK) {
            // The same answer whatever the reason, so it says nothing about which tokens exist.
            ResponseEntity.BodyBuilder failed = ResponseEntity.status(401);
            if (!viaBody) {
                failed.header(HttpHeaders.SET_COOKIE, cookies.clearCookie().toString());
            }
            return failed.body(Map.of("code", "SESSION_EXPIRED", "error", "Please sign in again."));
        }

        SessionService.IssuedTokens issued = result.tokens();
        AuthPrincipal who = result.principal();
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("token", issued.accessToken());
        response.put("type", "Bearer");
        response.put("expiresIn", Math.max(0, Duration.between(Instant.now(), issued.accessExpiresAt()).toSeconds()));
        response.put("username", who.username());
        response.put("name", who.name());
        response.put("roleType", who.role());
        response.put("userId", who.accountId());
        response.put("accountType", who.accountType().name());
        ResponseEntity.BodyBuilder ok = ResponseEntity.ok();
        if (viaBody) {
            response.put("refreshToken", issued.refreshToken());
        } else {
            ok.header(HttpHeaders.SET_COOKIE,
                    cookies.refreshCookie(issued.refreshToken(), issued.refreshExpiresAt()).toString());
        }
        return ok.body(response);
    }

    @GetMapping("/me")
    public Map<String, Object> me() {
        AuthPrincipal actor = signedIn();
        Map<String, Object> me = new LinkedHashMap<>();
        me.put("accountType", actor.accountType().name());
        me.put("userId", actor.accountId());
        me.put("username", actor.username());
        me.put("name", actor.name());
        me.put("roleType", actor.role());
        me.put("admin", actor.admin());
        me.put("sessionId", actor.sessionId());
        return me;
    }

    @GetMapping("/sessions")
    public List<Map<String, Object>> sessions() {
        AuthPrincipal actor = signedIn();
        return sessionService.activeSessions(actor.accountType(), actor.accountId()).stream()
                .map(session -> describe(session, actor.sessionId())).toList();
    }

    @DeleteMapping("/sessions/{sessionId}")
    public ResponseEntity<?> endSession(@PathVariable Long sessionId) {
        AuthPrincipal actor = signedIn();
        if (!sessionService.endOwn(sessionId, actor.accountType(), actor.accountId(), "SESSION_REVOKED")) {
            return ResponseEntity.status(404).body(Map.of("error", "No such session."));
        }
        ResponseEntity.BodyBuilder ok = ResponseEntity.ok();
        if (sessionId.equals(actor.sessionId())) {
            ok.header(HttpHeaders.SET_COOKIE, cookies.clearCookie().toString());
        }
        return ok.body(Map.of("message", "Session ended"));
    }

    /** Signs the caller out of every device. */
    @PostMapping("/logout-all")
    public ResponseEntity<?> logoutAll() {
        AuthPrincipal actor = signedIn();
        int ended = sessionService.endAll(actor.accountType(), actor.accountId(), "LOGOUT_ALL");
        if (actor.isStaff()) {
            users.findById(actor.accountId()).ifPresent(user -> {
                user.setLoggedIn(false);
                users.save(user);
            });
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookies.clearCookie().toString())
                .body(Map.of("message", "Signed out of all devices", "sessionsEnded", ended));
    }

    /** An administrator signs someone out of every device. */
    @DeleteMapping("/users/{accountType}/{accountId}/sessions")
    public ResponseEntity<?> revokeUserSessions(@PathVariable String accountType, @PathVariable Long accountId) {
        AuthPrincipal actor = signedIn();
        if (!actor.admin()) {
            throw new AccessRefusedException(403, "FORBIDDEN", "Only an administrator can sign other people out.");
        }
        AccountType type;
        try {
            type = AccountType.valueOf(accountType.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", "Account type must be USER or SALESPERSON."));
        }
        if (type == AccountType.USER && !actor.isSuperAdmin()
                && users.findById(accountId).map(user -> "SUPER_ADMIN".equals(user.getRoleType())).orElse(false)) {
            throw new AccessRefusedException(403, "FORBIDDEN", "Only a super admin can sign a super admin out.");
        }
        int ended = sessionService.endAll(type, accountId, "ADMIN_REVOKED");
        return ResponseEntity.ok(Map.of("message", "Sessions ended", "sessionsEnded", ended));
    }

    private static AuthPrincipal signedIn() {
        return CurrentActor.get().orElseThrow(
                () -> new AccessRefusedException(401, "AUTH_REQUIRED", "Please sign in again."));
    }

    private static Map<String, Object> describe(UserSession session, Long currentSessionId) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", session.getId());
        map.put("current", session.getId().equals(currentSessionId));
        map.put("deviceInfo", session.getDeviceInfo());
        map.put("ipAddress", session.getIpAddress());
        map.put("appVersion", session.getAppVersion());
        map.put("loginTime", session.getLoginTime());
        map.put("lastActivity", session.getLastActivity());
        map.put("expiresAt", session.getExpiresAt());
        return map;
    }
}

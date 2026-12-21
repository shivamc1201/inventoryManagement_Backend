package com.nector.userservice.interceptors.userLogin;

import com.nector.userservice.audit.AuditContext;
import com.nector.userservice.auth.AccessRefusedException;
import com.nector.userservice.auth.AuthCookies;
import com.nector.userservice.auth.LoginThrottle;
import com.nector.userservice.auth.SessionService;
import com.nector.userservice.common .BaseLoginResponse;
import com.nector.userservice.dto.UserDetailsDTO;
import com.nector.userservice.interceptors.userLogin.model.LoginRequest;
import com.nector.userservice.interceptors.userLogin.model.LoginResponse;
import com.nector.userservice.interceptors.userLogin.model.UnifiedLoginResponse;
import com.nector.userservice.interceptors.userLogin.service.LoginService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Authentication", description = "APIs for user authentication")
public class LoginController {

    private final LoginService loginService;
    private final AuthCookies cookies;
    private final LoginThrottle throttle;

    @PostMapping("/login")
    @Operation(summary = "User login", description = "Authenticate user with username and password and return permissions")
    @ApiResponse(responseCode = "200", description = "Login successful with permissions")
    @ApiResponse(responseCode = "400", description = "Invalid credentials")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        log.info("Entering login()");
        String ip = AuditContext.clientIp() != null ? AuditContext.clientIp() : http.getRemoteAddr();
        if (!throttle.allow("login", ip, 60, Duration.ofMinutes(1))) {
            throw new AccessRefusedException(429, "TOO_MANY_ATTEMPTS", "Too many requests. Try again in a minute.");
        }
        try {
            BaseLoginResponse response = loginService.authenticateWithPermissions(request);
            log.info("Exiting login() - login successful");
            return withTokens(response, http);
        } catch (AccessRefusedException locked) {
            throw locked;
        } catch (RuntimeException e) {
            log.warn("Exiting login() - login failed - {}", e.getMessage());
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * The access token goes in the body. The refresh token goes in an HttpOnly cookie for browsers, or in the body for
     * the Android app, which keeps it in secure storage because a WebView cannot be relied on to keep a cookie.
     */
    private ResponseEntity<?> withTokens(BaseLoginResponse response, HttpServletRequest http) {
        Object attribute = http.getAttribute(SessionService.ISSUED_ATTRIBUTE);
        if (!(attribute instanceof SessionService.IssuedTokens issued)) {
            return ResponseEntity.ok(response);
        }
        boolean nativeApp = AuthCookies.isNativeApp(http);
        int expiresIn = (int) Math.max(0, Duration.between(Instant.now(), issued.accessExpiresAt()).toSeconds());
        String body = nativeApp ? issued.refreshToken() : null;
        if (response instanceof LoginResponse r) {
            r.setExpiresIn(expiresIn);
            r.setRefreshToken(body);
        } else if (response instanceof UnifiedLoginResponse r) {
            r.setExpiresIn(expiresIn);
            r.setRefreshToken(body);
        }
        ResponseEntity.BodyBuilder ok = ResponseEntity.ok();
        if (!nativeApp) {
            ok.header(HttpHeaders.SET_COOKIE, cookies.refreshCookie(issued.refreshToken(), issued.refreshExpiresAt()).toString());
        }
        return ok.body(response);
    }

    @PostMapping("/login/secondUser")
    @ApiResponse(responseCode = "200", description = "Second user login successful")
    public ResponseEntity<?> loginSecondUser(@Valid @RequestBody LoginRequest request) {
        log.info("Entering loginSecondUser()");
        try {
            LoginResponse response = loginService.authenticateSecondUser(request);
            log.info("Exiting loginSecondUser() - login successful");
            return ResponseEntity.ok(response);
        } catch (RuntimeException e) {
            log.warn("Exiting loginSecondUser() - login failed - {}", e.getMessage());
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/user/{userprofile}")
    @Operation(summary = "Get user details by username", description = "Retrieve user details using username")
    @ApiResponse(responseCode = "200", description = "User details retrieved successfully")
    @ApiResponse(responseCode = "404", description = "User not found")
    public ResponseEntity<?> getUserDetailsByUsername(@PathVariable String username) {
        log.info("Entering getUserDetailsByUsername() for username: {}", username);
        try {
            UserDetailsDTO userDetails = loginService.getUserDetailsByUsername(username);
            log.info("Exiting getUserDetailsByUsername() - found user: {}", username);
            return ResponseEntity.ok(userDetails);
        } catch (RuntimeException e) {
            log.warn("Exiting getUserDetailsByUsername() - user not found: {} - {}", username, e.getMessage());
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", e.getMessage()));
        }
    }
}

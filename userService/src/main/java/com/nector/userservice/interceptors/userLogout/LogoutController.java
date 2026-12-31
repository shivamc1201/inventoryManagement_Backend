package com.nector.userservice.interceptors.userLogout;

import com.nector.userservice.auth.AuthCookies;
import com.nector.userservice.auth.AuthPrincipal;
import com.nector.userservice.auth.CurrentActor;
import com.nector.userservice.interceptors.userLogout.model.LogoutRequest;
import com.nector.userservice.interceptors.userLogout.model.LogoutResponse;
import com.nector.userservice.interceptors.userLogout.service.LogoutService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Authentication", description = "APIs for user authentication")
public class LogoutController {

    private final LogoutService logoutService;
    private final AuthCookies cookies;

    /**
     * Ends the current login. It works with a valid access token, or with the refresh token alone (cookie or body), so
     * a person whose access token has just expired can still sign out. The refresh cookie is always cleared.
     */
    @PostMapping("/logout")
    @Operation(summary = "User logout", description = "Logout user and invalidate token")
    @ApiResponse(responseCode = "200", description = "Logout successful")
    public ResponseEntity<?> logout(@RequestBody(required = false) LogoutRequest request, HttpServletRequest http) {
        log.info("Entering logout()");
        LogoutRequest body = request != null ? request : new LogoutRequest();
        try {
            AuthPrincipal actor = CurrentActor.get().orElse(null);
            String fromCookie = cookies.read(http);
            String refreshToken = body.getRefreshToken() != null && !body.getRefreshToken().isBlank()
                    ? body.getRefreshToken() : fromCookie;
            LogoutResponse response;
            if (actor == null && refreshToken != null) {
                // A cookie is sent by the browser on its own, so a cookie-only request must show it is ours.
                if (body.getRefreshToken() == null || body.getRefreshToken().isBlank()) {
                    cookies.requireBrowserIntent(http);
                }
                response = logoutService.logoutWithRefreshToken(refreshToken);
            } else {
                response = logoutService.logoutUser(body);
            }
            log.info("Exiting logout() - logout successful");
            return ResponseEntity.ok()
                    .header(HttpHeaders.SET_COOKIE, cookies.clearCookie().toString())
                    .body(response);
        } catch (com.nector.userservice.auth.AccessRefusedException refused) {
            throw refused;
        } catch (RuntimeException e) {
            log.warn("Exiting logout() - logout failed: {}", e.getMessage());
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }
}

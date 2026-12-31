package com.nector.userservice.auth;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;

/**
 * The refresh-token cookie of browser logins: HttpOnly, so scripts never see it, and limited to /api/auth, so it is
 * sent to no other route. Because a browser attaches it by itself, calls that rely on it must also pass
 * {@link #requireBrowserIntent}.
 */
@Component
@RequiredArgsConstructor
public class AuthCookies {

    /** A header that a page on another site cannot add to a request without our CORS rules allowing it. */
    public static final String INTENT_HEADER = "X-Requested-With";
    public static final String INTENT_VALUE = "ims-web";
    /** Sent by the Android app. It keeps its refresh token itself and sends it in the body, not in a cookie. */
    public static final String CLIENT_HEADER = "X-Client-Type";

    private static final String PATH = "/api/auth";

    private final AuthSettings settings;

    public ResponseCookie refreshCookie(String refreshToken, Instant expiresAt) {
        Duration life = Duration.between(Instant.now(), expiresAt);
        return base(refreshToken).maxAge(life.isNegative() ? Duration.ZERO : life).build();
    }

    public ResponseCookie clearCookie() {
        return base("").maxAge(Duration.ZERO).build();
    }

    private ResponseCookie.ResponseCookieBuilder base(String value) {
        ResponseCookie.ResponseCookieBuilder builder = ResponseCookie.from(settings.getCookieName(), value)
                .httpOnly(true)
                .secure(settings.isCookieSecure())
                .sameSite(settings.getCookieSameSite())
                .path(PATH);
        if (!settings.getCookieDomain().isEmpty()) {
            builder.domain(settings.getCookieDomain());
        }
        return builder;
    }

    /** The refresh token in the request's cookie, or null. */
    public String read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (settings.getCookieName().equals(cookie.getName()) && cookie.getValue() != null
                    && !cookie.getValue().isBlank()) {
                return cookie.getValue();
            }
        }
        return null;
    }

    public static boolean isNativeApp(HttpServletRequest request) {
        return "native".equalsIgnoreCase(request.getHeader(CLIENT_HEADER));
    }

    /**
     * Refuses a call that rides on the cookie unless it looks like it came from our own web app: it must carry the
     * intent header, and its Origin (or, failing that, Referer) must be one of the allowed origins.
     */
    public void requireBrowserIntent(HttpServletRequest request) {
        if (!INTENT_VALUE.equals(request.getHeader(INTENT_HEADER))) {
            throw new AccessRefusedException(403, "CSRF", "This request was not accepted.");
        }
        String origin = request.getHeader("Origin");
        if (origin == null || origin.isBlank()) {
            origin = originOf(request.getHeader("Referer"));
        }
        if (origin != null && !settings.isAllowedOrigin(origin)) {
            throw new AccessRefusedException(403, "CSRF", "This request was not accepted.");
        }
    }

    private static String originOf(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(url);
            if (uri.getScheme() == null || uri.getHost() == null) {
                return null;
            }
            return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() == -1 ? "" : ":" + uri.getPort());
        } catch (IllegalArgumentException e) {
            return "invalid";
        }
    }
}

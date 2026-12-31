package com.nector.userservice.auth;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;

/**
 * Settings for sign-in tokens, cookies and the origins allowed to call the API. Everything can be set with an
 * environment variable; the defaults suit local development, except the signing key, which has none.
 */
@Component
@Getter
@Slf4j
public class AuthSettings {

    private final byte[] signingKey;
    private final String issuer;
    private final String audience;
    private final Duration accessTtl;
    private final Duration clockSkew;
    private final Duration refreshGrace;
    private final String cookieName;
    private final boolean cookieSecure;
    private final String cookieSameSite;
    private final String cookieDomain;
    private final List<String> allowedOrigins;

    public AuthSettings(
            @Value("${app.auth.jwt.secret:}") String secret,
            @Value("${app.auth.jwt.issuer:nayla-ims}") String issuer,
            @Value("${app.auth.jwt.audience:nayla-ims-api}") String audience,
            @Value("${app.auth.jwt.access-ttl:PT10M}") Duration accessTtl,
            @Value("${app.auth.jwt.clock-skew:PT30S}") Duration clockSkew,
            @Value("${app.auth.refresh.grace:PT10S}") Duration refreshGrace,
            @Value("${app.auth.cookie.name:ims_rt}") String cookieName,
            @Value("${app.auth.cookie.secure:true}") boolean cookieSecure,
            @Value("${app.auth.cookie.same-site:Lax}") String cookieSameSite,
            @Value("${app.auth.cookie.domain:}") String cookieDomain,
            @Value("${app.cors.allowed-origins:https://www.imsnectarorigin.com,https://imsnectarorigin.com,"
                    + "http://localhost:4200,http://localhost:3000,http://localhost:8100,"
                    + "https://localhost,http://localhost,capacitor://localhost,ionic://localhost}")
            String allowedOrigins) {
        if (secret == null || secret.isBlank()) {
            byte[] random = new byte[48];
            new SecureRandom().nextBytes(random);
            this.signingKey = random;
            log.warn("app.auth.jwt.secret is not set: using a key made at start-up. Access tokens stop being valid "
                    + "when the server restarts (people sign back in silently with their refresh token), and several "
                    + "servers would not accept each other's tokens. Set APP_AUTH_JWT_SECRET to a random value of at "
                    + "least 32 characters.");
        } else {
            byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
            if (bytes.length < 32) {
                throw new IllegalStateException("app.auth.jwt.secret must be at least 32 characters long");
            }
            this.signingKey = bytes;
        }
        this.issuer = issuer;
        this.audience = audience;
        this.accessTtl = accessTtl;
        this.clockSkew = clockSkew;
        this.refreshGrace = refreshGrace;
        this.cookieName = cookieName;
        this.cookieSecure = cookieSecure;
        this.cookieSameSite = cookieSameSite;
        this.cookieDomain = cookieDomain == null ? "" : cookieDomain.trim();
        this.allowedOrigins = Arrays.stream(allowedOrigins.split(",")).map(String::trim).filter(s -> !s.isEmpty())
                .toList();
        if (this.cookieSameSite.equalsIgnoreCase("None") && !this.cookieSecure) {
            throw new IllegalStateException("A SameSite=None cookie must be Secure (app.auth.cookie.secure=true)");
        }
    }

    public boolean isAllowedOrigin(String origin) {
        return origin != null && allowedOrigins.contains(origin);
    }
}

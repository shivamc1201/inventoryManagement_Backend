package com.nector.userservice.chat;

import com.nector.userservice.auth.AuthSettings;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.text.ParseException;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;

/**
 * Distributors have no login session, so chat gives them a token of their own at sign-in. It opens chat and nothing
 * else: its audience differs from the access token's, so neither is accepted in place of the other.
 */
@Component
public class ChatTokens {

    private static final String AUDIENCE = "nayla-ims-chat";

    public record Claim(Long distributorId, Instant expiresAt) {
    }

    private final AuthSettings settings;
    private final Duration ttl;

    public ChatTokens(AuthSettings settings, @Value("${app.chat.distributor-token-ttl:P30D}") Duration ttl) {
        this.settings = settings;
        this.ttl = ttl;
    }

    public String issueForDistributor(Long distributorId) {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(settings.getIssuer())
                .audience(AUDIENCE)
                .subject(String.valueOf(distributorId))
                .expirationTime(Date.from(Instant.now().plus(ttl)))
                .build();
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
            jwt.sign(new MACSigner(settings.getSigningKey()));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("Could not sign the chat token", e);
        }
    }

    Optional<Claim> verify(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            if (!JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm())
                    || !jwt.verify(new MACVerifier(settings.getSigningKey()))) {
                return Optional.empty();
            }
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            Date expires = claims.getExpirationTime();
            if (!settings.getIssuer().equals(claims.getIssuer()) || !claims.getAudience().contains(AUDIENCE)
                    || expires == null || !expires.toInstant().isAfter(Instant.now())) {
                return Optional.empty();
            }
            return Optional.of(new Claim(Long.valueOf(claims.getSubject()), expires.toInstant()));
        } catch (ParseException | JOSEException | RuntimeException e) {
            return Optional.empty();
        }
    }
}

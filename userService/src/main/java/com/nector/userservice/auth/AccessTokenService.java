package com.nector.userservice.auth;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.text.ParseException;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * Makes and checks the short-lived access token, a signed JWT (HS256).
 * <p>
 * It carries only who and which session: sub (account id), act (account type), sid (session id), jti, iat, exp,
 * iss and aud. Roles and rights are never put in it; they are read from the database on each request, so a change
 * of role or rights applies at once.
 */
@Service
@Slf4j
public class AccessTokenService {

    public enum Status { VALID, EXPIRED, INVALID }

    public record Claims(Long sessionId, AccountType accountType, Long accountId, String tokenId, Instant expiresAt) {
    }

    public record Result(Status status, Claims claims) {
        static Result of(Status status) {
            return new Result(status, null);
        }
    }

    /** A made token and when it stops working. */
    public record Issued(String token, Instant expiresAt) {
    }

    private final AuthSettings settings;

    public AccessTokenService(AuthSettings settings) {
        this.settings = settings;
    }

    public Issued issue(Long sessionId, AccountType accountType, Long accountId) {
        Instant now = Instant.now();
        Instant expires = now.plus(settings.getAccessTtl());
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(settings.getIssuer())
                .audience(settings.getAudience())
                .subject(String.valueOf(accountId))
                .claim("act", accountType.name())
                .claim("sid", sessionId)
                .jwtID(UUID.randomUUID().toString())
                .issueTime(Date.from(now))
                .notBeforeTime(Date.from(now))
                .expirationTime(Date.from(expires))
                .build();
        try {
            SignedJWT jwt = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(), claims);
            jwt.sign(new MACSigner(settings.getSigningKey()));
            return new Issued(jwt.serialize(), expires);
        } catch (JOSEException e) {
            throw new IllegalStateException("Could not sign the access token", e);
        }
    }

    public Result verify(String token) {
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            // Only the algorithm we sign with: never "none", and never one picked by whoever made the token.
            if (!JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm())
                    || !jwt.verify(new MACVerifier(settings.getSigningKey()))) {
                return Result.of(Status.INVALID);
            }
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            if (!settings.getIssuer().equals(claims.getIssuer())
                    || claims.getAudience() == null || !claims.getAudience().contains(settings.getAudience())
                    || claims.getJWTID() == null || claims.getExpirationTime() == null
                    || claims.getSubject() == null || claims.getClaim("sid") == null) {
                return Result.of(Status.INVALID);
            }
            Instant now = Instant.now();
            long skew = settings.getClockSkew().toSeconds();
            if (claims.getNotBeforeTime() != null && claims.getNotBeforeTime().toInstant().minusSeconds(skew).isAfter(now)) {
                return Result.of(Status.INVALID);
            }
            Instant expires = claims.getExpirationTime().toInstant();
            if (!expires.plusSeconds(skew).isAfter(now)) {
                return Result.of(Status.EXPIRED);
            }
            AccountType type = AccountType.valueOf(String.valueOf(claims.getClaim("act")));
            Claims parsed = new Claims(((Number) claims.getClaim("sid")).longValue(), type,
                    Long.valueOf(claims.getSubject()), claims.getJWTID(), expires);
            return new Result(Status.VALID, parsed);
        } catch (ParseException | JOSEException | RuntimeException e) {
            return Result.of(Status.INVALID);
        }
    }
}

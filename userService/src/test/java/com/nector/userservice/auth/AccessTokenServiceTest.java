package com.nector.userservice.auth;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AccessTokenServiceTest {

    private final AccessTokenService service = new AccessTokenService(TestAuth.settings());

    @Test
    void aTokenItMadeVerifiesAndCarriesOnlyWhoAndWhichSession() throws Exception {
        AccessTokenService.Issued issued = service.issue(11L, AccountType.USER, 7L);

        AccessTokenService.Result result = service.verify(issued.token());

        assertThat(result.status()).isEqualTo(AccessTokenService.Status.VALID);
        assertThat(result.claims().sessionId()).isEqualTo(11L);
        assertThat(result.claims().accountId()).isEqualTo(7L);
        assertThat(result.claims().accountType()).isEqualTo(AccountType.USER);
        assertThat(result.claims().tokenId()).isNotBlank();
        // Minimal claims: no role, no permissions, no profile.
        JWTClaimsSet claims = SignedJWT.parse(issued.token()).getJWTClaimsSet();
        assertThat(claims.getClaims().keySet())
                .containsExactlyInAnyOrder("iss", "aud", "sub", "act", "sid", "jti", "iat", "nbf", "exp");
        assertThat(claims.getExpirationTime().toInstant())
                .isBetween(Instant.now().plus(Duration.ofMinutes(9)), Instant.now().plus(Duration.ofMinutes(11)));
    }

    @Test
    void everyTokenHasItsOwnId() {
        String first = service.issue(1L, AccountType.USER, 7L).token();
        String second = service.issue(1L, AccountType.USER, 7L).token();

        assertThat(service.verify(first).claims().tokenId()).isNotEqualTo(service.verify(second).claims().tokenId());
    }

    @Test
    void anExpiredTokenIsReportedAsExpired() {
        AccessTokenService past = new AccessTokenService(TestAuth.settings(Duration.ofMinutes(-5), TestAuth.SECRET));

        assertThat(service.verify(past.issue(1L, AccountType.USER, 7L).token()).status())
                .isEqualTo(AccessTokenService.Status.EXPIRED);
    }

    @Test
    void aTokenSignedWithAnotherKeyIsRejected() {
        AccessTokenService other = new AccessTokenService(
                TestAuth.settings(Duration.ofMinutes(10), "another-signing-key-another-signing-key-99"));

        assertThat(service.verify(other.issue(1L, AccountType.USER, 7L).token()).status())
                .isEqualTo(AccessTokenService.Status.INVALID);
    }

    @Test
    void aTamperedPayloadIsRejected() {
        String token = service.issue(1L, AccountType.SALESPERSON, 7L).token();
        String[] parts = token.split("\\.");
        // Same header and signature, different payload (a forged id).
        String forged = parts[0] + "." + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                "{\"sub\":\"1\",\"act\":\"USER\",\"sid\":1}".getBytes()) + "." + parts[2];

        assertThat(service.verify(forged).status()).isEqualTo(AccessTokenService.Status.INVALID);
    }

    @Test
    void anUnsignedTokenIsRejected() {
        JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer("nayla-ims").audience("nayla-ims-api")
                .subject("1").claim("act", "USER").claim("sid", 1L).jwtID("x")
                .expirationTime(Date.from(Instant.now().plusSeconds(600))).build();

        assertThat(service.verify(new PlainJWT(claims).serialize()).status())
                .isEqualTo(AccessTokenService.Status.INVALID);
    }

    @Test
    void aDifferentSigningAlgorithmIsRejected() throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer("nayla-ims").audience("nayla-ims-api")
                .subject("1").claim("act", "USER").claim("sid", 1L).jwtID("x")
                .expirationTime(Date.from(Instant.now().plusSeconds(600))).build();
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS512), claims);
        jwt.sign(new MACSigner((TestAuth.SECRET + TestAuth.SECRET).getBytes()));

        assertThat(service.verify(jwt.serialize()).status()).isEqualTo(AccessTokenService.Status.INVALID);
    }

    @Test
    void wrongIssuerOrAudienceIsRejected() throws Exception {
        for (String[] pair : new String[][]{{"someone-else", "nayla-ims-api"}, {"nayla-ims", "another-api"}}) {
            JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(pair[0]).audience(List.of(pair[1]))
                    .subject("1").claim("act", "USER").claim("sid", 1L).jwtID("x")
                    .expirationTime(Date.from(Instant.now().plusSeconds(600))).build();
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
            jwt.sign(new MACSigner(TestAuth.SECRET.getBytes()));

            assertThat(service.verify(jwt.serialize()).status()).as(pair[0] + "/" + pair[1])
                    .isEqualTo(AccessTokenService.Status.INVALID);
        }
    }

    @Test
    void anOldOpaqueTokenAndGarbageAreRejected() {
        assertThat(service.verify("7Kx9Q2mLr0o3uYVbTeNf4dHsAaBc1Dz-Wq5Pj8Rg6Xk").status())
                .isEqualTo(AccessTokenService.Status.INVALID);
        assertThat(service.verify("a.b.c").status()).isEqualTo(AccessTokenService.Status.INVALID);
        assertThat(service.verify("").status()).isEqualTo(AccessTokenService.Status.INVALID);
    }
}

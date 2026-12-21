package com.nector.userservice.auth;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** The settings and token beans as Spring builds them: property names, defaults and conversions. No database. */
class AuthBeansTest {

    // SpringApplication installs this conversion service (it turns "PT10M" into a Duration); a bare runner does not.
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(context -> context.getBeanFactory().setConversionService(
                    org.springframework.boot.convert.ApplicationConversionService.getSharedInstance()))
            .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
            .withUserConfiguration(AuthSettings.class, AccessTokenService.class, AuthCookies.class,
                    LoginThrottle.class, PasswordService.class);

    @Test
    void startsWithSafeDefaultsAndAnEphemeralKeyWhenNoSecretIsSet() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            AuthSettings settings = context.getBean(AuthSettings.class);
            assertThat(settings.getAccessTtl()).isEqualTo(Duration.ofMinutes(10));
            assertThat(settings.getRefreshGrace()).isEqualTo(Duration.ofSeconds(10));
            assertThat(settings.isCookieSecure()).isTrue();
            assertThat(settings.getCookieSameSite()).isEqualTo("Lax");
            assertThat(settings.getCookieName()).isEqualTo("ims_rt");
            assertThat(settings.getSigningKey()).hasSizeGreaterThanOrEqualTo(32);
            // The default list names our web and app origins, never a wildcard.
            assertThat(settings.getAllowedOrigins()).contains("https://www.imsnectarorigin.com", "https://localhost",
                    "http://localhost:4200").doesNotContain("*");
            // A token made with the generated key verifies with the same bean.
            AccessTokenService tokens = context.getBean(AccessTokenService.class);
            assertThat(tokens.verify(tokens.issue(1L, AccountType.USER, 2L).token()).status())
                    .isEqualTo(AccessTokenService.Status.VALID);
        });
    }

    @Test
    void readsEverySettingFromProperties() {
        runner.withPropertyValues(
                "app.auth.jwt.secret=an-environment-secret-an-environment-secret",
                "app.auth.jwt.access-ttl=PT5M",
                "app.auth.jwt.issuer=my-issuer",
                "app.auth.jwt.audience=my-audience",
                "app.auth.refresh.grace=PT3S",
                "app.auth.cookie.secure=false",
                "app.auth.cookie.same-site=Strict",
                "app.auth.cookie.domain=.example.test",
                "app.cors.allowed-origins=https://a.example, https://b.example").run(context -> {
            assertThat(context).hasNotFailed();
            AuthSettings settings = context.getBean(AuthSettings.class);
            assertThat(settings.getAccessTtl()).isEqualTo(Duration.ofMinutes(5));
            assertThat(settings.getIssuer()).isEqualTo("my-issuer");
            assertThat(settings.getAudience()).isEqualTo("my-audience");
            assertThat(settings.getRefreshGrace()).isEqualTo(Duration.ofSeconds(3));
            assertThat(settings.isCookieSecure()).isFalse();
            assertThat(settings.getCookieSameSite()).isEqualTo("Strict");
            assertThat(settings.getCookieDomain()).isEqualTo(".example.test");
            assertThat(settings.getAllowedOrigins()).containsExactly("https://a.example", "https://b.example");
            assertThat(settings.getSigningKey()).isEqualTo("an-environment-secret-an-environment-secret".getBytes());
        });
    }

    @Test
    void refusesToStartWithAWeakSigningKey() {
        runner.withPropertyValues("app.auth.jwt.secret=short").run(context -> assertThat(context).hasFailed());
    }
}

package com.nector.userservice.auth;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthCookiesTest {

    private final AuthCookies cookies = new AuthCookies(TestAuth.settings());

    private static MockHttpServletRequest request(String intent, String origin, String referer) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/refresh");
        if (intent != null) {
            request.addHeader("X-Requested-With", intent);
        }
        if (origin != null) {
            request.addHeader("Origin", origin);
        }
        if (referer != null) {
            request.addHeader("Referer", referer);
        }
        return request;
    }

    @Test
    void theRefreshCookieIsHttpOnlySecureSameSiteAndLimitedToTheAuthRoutes() {
        String header = cookies.refreshCookie("abc123", Instant.now().plusSeconds(3600)).toString();

        assertThat(header).startsWith("ims_rt=abc123")
                .contains("HttpOnly").contains("Secure").contains("SameSite=Lax").contains("Path=/api/auth")
                .containsPattern("Max-Age=(3599|3600)");
    }

    @Test
    void clearingTheCookieEmptiesItAtOnce() {
        assertThat(cookies.clearCookie().toString()).startsWith("ims_rt=;").contains("Max-Age=0")
                .contains("HttpOnly").contains("Path=/api/auth");
    }

    @Test
    void readsOnlyItsOwnCookie() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie("other", "x"), new Cookie("ims_rt", "the-token"));

        assertThat(cookies.read(request)).isEqualTo("the-token");
        assertThat(cookies.read(new MockHttpServletRequest())).isNull();
    }

    @Test
    void aRequestFromOurPageWithTheIntentHeaderIsAccepted() {
        assertThatCode(() -> cookies.requireBrowserIntent(request("ims-web", TestAuth.ORIGIN, null)))
                .doesNotThrowAnyException();
        assertThatCode(() -> cookies.requireBrowserIntent(request("ims-web", null, TestAuth.ORIGIN + "/dashboard")))
                .doesNotThrowAnyException();
        // A tool with no Origin and no Referer, but the header: not a browser cross-site request.
        assertThatCode(() -> cookies.requireBrowserIntent(request("ims-web", null, null))).doesNotThrowAnyException();
    }

    @Test
    void aRequestWithoutTheHeaderIsRefused() {
        assertThatThrownBy(() -> cookies.requireBrowserIntent(request(null, TestAuth.ORIGIN, null)))
                .isInstanceOfSatisfying(AccessRefusedException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(403);
                    assertThat(e.getCode()).isEqualTo("CSRF");
                });
        assertThatThrownBy(() -> cookies.requireBrowserIntent(request("XMLHttpRequest", TestAuth.ORIGIN, null)))
                .isInstanceOf(AccessRefusedException.class);
    }

    @Test
    void aRequestFromAnotherSiteIsRefusedEvenWithTheHeader() {
        assertThatThrownBy(() -> cookies.requireBrowserIntent(request("ims-web", "https://evil.example", null)))
                .isInstanceOf(AccessRefusedException.class);
        assertThatThrownBy(() -> cookies.requireBrowserIntent(request("ims-web", null, "https://evil.example/page")))
                .isInstanceOf(AccessRefusedException.class);
        assertThatThrownBy(() -> cookies.requireBrowserIntent(request("ims-web", TestAuth.ORIGIN + ".evil.example", null)))
                .isInstanceOf(AccessRefusedException.class);
    }

    @Test
    void theAndroidAppIsRecognisedByItsHeader() {
        MockHttpServletRequest app = new MockHttpServletRequest();
        app.addHeader("X-Client-Type", "native");

        assertThat(AuthCookies.isNativeApp(app)).isTrue();
        assertThat(AuthCookies.isNativeApp(new MockHttpServletRequest())).isFalse();
    }

    @Test
    void aSameSiteNoneCookieMustBeSecure() {
        assertThatThrownBy(() -> new AuthSettings(TestAuth.SECRET, "i", "a", java.time.Duration.ofMinutes(10),
                java.time.Duration.ofSeconds(30), java.time.Duration.ofSeconds(10), "c", false, "None", "", "https://a"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aShortSigningKeyIsRefused() {
        assertThatThrownBy(() -> TestAuth.settings(java.time.Duration.ofMinutes(10), "too-short"))
                .isInstanceOf(IllegalStateException.class);
    }
}

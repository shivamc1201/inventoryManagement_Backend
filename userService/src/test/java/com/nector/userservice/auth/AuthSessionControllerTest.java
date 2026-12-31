package com.nector.userservice.auth;

import com.nector.userservice.exception.GlobalExceptionHandler;
import com.nector.userservice.model.User;
import com.nector.userservice.model.UserSession;
import com.nector.userservice.repository.UserRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AuthSessionControllerTest {

    @Mock
    private SessionService sessionService;
    @Mock
    private UserRepository users;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new AuthSessionController(sessionService,
                        new AuthCookies(TestAuth.settings()), new LoginThrottle(), users))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void signIn(AccountType type, long id, String role, boolean admin, long sessionId) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(
                new AuthPrincipal(type, id, "asha", "Asha Rao", role, admin, sessionId), null, List.of()));
        SecurityContextHolder.setContext(context);
    }

    private SessionService.RefreshResult renewed() {
        SessionService.IssuedTokens tokens = new SessionService.IssuedTokens(5L, "new.access.token", Instant.now().plusSeconds(600),
                "new-refresh-token", Instant.now().plusSeconds(3600));
        return new SessionService.RefreshResult(SessionService.RefreshStatus.OK, tokens,
                new AuthPrincipal(AccountType.USER, 7L, "asha", "Asha Rao", "ADMIN", true, 5L));
    }

    // ---- refresh ----

    @Test
    void refreshWithTheCookieNeedsTheIntentHeader() throws Exception {
        mvc.perform(post("/api/auth/refresh").cookie(new Cookie("ims_rt", "old")).header("Origin", TestAuth.ORIGIN))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF"));
        verifyNoInteractions(sessionService);
    }

    @Test
    void refreshFromAnotherSiteIsRefusedEvenWithTheCookieAndHeader() throws Exception {
        mvc.perform(post("/api/auth/refresh").cookie(new Cookie("ims_rt", "old"))
                        .header("X-Requested-With", "ims-web").header("Origin", "https://evil.example"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF"));
        verifyNoInteractions(sessionService);
    }

    @Test
    void refreshWithTheCookieReturnsANewAccessTokenAndRotatesTheCookie() throws Exception {
        when(sessionService.refresh("old")).thenReturn(renewed());

        mvc.perform(post("/api/auth/refresh").cookie(new Cookie("ims_rt", "old"))
                        .header("X-Requested-With", "ims-web").header("Origin", TestAuth.ORIGIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").value("new.access.token"))
                .andExpect(jsonPath("$.username").value("asha"))
                .andExpect(jsonPath("$.expiresIn").isNumber())
                // a browser never receives the refresh token in the body
                .andExpect(jsonPath("$.refreshToken").doesNotExist())
                .andExpect(header().string("Set-Cookie", containsString("ims_rt=new-refresh-token")))
                .andExpect(header().string("Set-Cookie", containsString("HttpOnly")));
    }

    @Test
    void theAndroidAppRefreshesWithTheBodyAndGetsTheNewTokenInTheBody() throws Exception {
        when(sessionService.refresh("app-token")).thenReturn(renewed());

        mvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"app-token\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refreshToken").value("new-refresh-token"))
                .andExpect(header().doesNotExist("Set-Cookie"));
    }

    @Test
    void aFailedRefreshAnswersTheSameWhateverTheReasonAndClearsTheCookie() throws Exception {
        for (SessionService.RefreshStatus failure : List.of(SessionService.RefreshStatus.INVALID,
                SessionService.RefreshStatus.EXPIRED, SessionService.RefreshStatus.REVOKED,
                SessionService.RefreshStatus.REUSED)) {
            when(sessionService.refresh("old")).thenReturn(SessionService.RefreshResult.of(failure));

            mvc.perform(post("/api/auth/refresh").cookie(new Cookie("ims_rt", "old"))
                            .header("X-Requested-With", "ims-web"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("SESSION_EXPIRED"))
                    .andExpect(jsonPath("$.error").value("Please sign in again."))
                    .andExpect(header().string("Set-Cookie", containsString("Max-Age=0")));
        }
    }

    @Test
    void refreshWithNoTokenAtAllIsAnAnonymousRefusal() throws Exception {
        mvc.perform(post("/api/auth/refresh"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_EXPIRED"));
        verifyNoInteractions(sessionService);
    }

    @Test
    void refreshIsRateLimitedPerAddress() throws Exception {
        when(sessionService.refresh(anyString())).thenReturn(renewed());
        for (int i = 0; i < 120; i++) {
            mvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"refreshToken\":\"app-token\"}")).andExpect(status().isOk());
        }

        mvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"app-token\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_ATTEMPTS"));
    }

    // ---- who am I, my sessions ----

    @Test
    void meNeedsASignedInCaller() throws Exception {
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
        mvc.perform(get("/api/auth/sessions")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/logout-all")).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/auth/sessions/5")).andExpect(status().isUnauthorized());
    }

    @Test
    void meDescribesTheCallerWithoutAnySecret() throws Exception {
        signIn(AccountType.USER, 7L, "ADMIN", true, 5L);

        mvc.perform(get("/api/auth/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("asha"))
                .andExpect(jsonPath("$.roleType").value("ADMIN"))
                .andExpect(jsonPath("$.sessionId").value(5))
                .andExpect(jsonPath("$.password").doesNotExist());
    }

    @Test
    void sessionsListMarksTheCurrentOne() throws Exception {
        signIn(AccountType.USER, 7L, "ADMIN", true, 5L);
        UserSession laptop = session(5L, "Chrome on Windows");
        UserSession phone = session(6L, "Android app");
        when(sessionService.activeSessions(AccountType.USER, 7L)).thenReturn(List.of(laptop, phone));

        mvc.perform(get("/api/auth/sessions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].current").value(true))
                .andExpect(jsonPath("$[1].current").value(false))
                .andExpect(jsonPath("$[1].deviceInfo").value("Android app"))
                .andExpect(jsonPath("$[0].sessionToken").doesNotExist());
    }

    private static UserSession session(long id, String device) {
        UserSession session = new UserSession();
        session.setId(id);
        session.setDeviceInfo(device);
        session.setSessionToken("family-id-not-a-secret");
        session.setLoginTime(Instant.now());
        return session;
    }

    @Test
    void aPersonCanEndOneOfTheirOwnSessionsButNotSomeoneElses() throws Exception {
        signIn(AccountType.USER, 7L, "ADMIN", true, 5L);
        when(sessionService.endOwn(6L, AccountType.USER, 7L, "SESSION_REVOKED")).thenReturn(true);
        when(sessionService.endOwn(99L, AccountType.USER, 7L, "SESSION_REVOKED")).thenReturn(false);

        mvc.perform(delete("/api/auth/sessions/6")).andExpect(status().isOk())
                .andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(delete("/api/auth/sessions/99")).andExpect(status().isNotFound());
        // Ending the session you are using also clears your cookie.
        when(sessionService.endOwn(5L, AccountType.USER, 7L, "SESSION_REVOKED")).thenReturn(true);
        mvc.perform(delete("/api/auth/sessions/5")).andExpect(status().isOk())
                .andExpect(header().string("Set-Cookie", containsString("Max-Age=0")));
    }

    @Test
    void logoutAllEndsEverySessionAndClearsTheCookie() throws Exception {
        signIn(AccountType.USER, 7L, "ADMIN", true, 5L);
        when(sessionService.endAll(AccountType.USER, 7L, "LOGOUT_ALL")).thenReturn(3);
        when(users.findById(7L)).thenReturn(Optional.of(new User()));

        mvc.perform(post("/api/auth/logout-all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sessionsEnded").value(3))
                .andExpect(header().string("Set-Cookie", containsString("Max-Age=0")));
    }

    // ---- admin sign-out ----

    @Test
    void onlyAnAdministratorCanSignSomeoneElseOut() throws Exception {
        signIn(AccountType.SALESPERSON, 4L, "SALES_EXECUTIVE", false, 9L);

        mvc.perform(delete("/api/auth/users/USER/7/sessions"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        verify(sessionService, never()).endAll(any(), anyLong(), anyString());
    }

    @Test
    void anAdministratorEndsAnotherAccountsSessions() throws Exception {
        signIn(AccountType.USER, 1L, "ADMIN", true, 9L);
        when(users.findById(7L)).thenReturn(Optional.of(user("HR_EXECUTIVE")));
        when(sessionService.endAll(AccountType.USER, 7L, "ADMIN_REVOKED")).thenReturn(2);

        mvc.perform(delete("/api/auth/users/user/7/sessions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sessionsEnded").value(2));
    }

    @Test
    void anOrdinaryAdminCannotSignASuperAdminOut() throws Exception {
        signIn(AccountType.USER, 1L, "ADMIN", true, 9L);
        when(users.findById(7L)).thenReturn(Optional.of(user("SUPER_ADMIN")));

        mvc.perform(delete("/api/auth/users/USER/7/sessions")).andExpect(status().isForbidden());
        verify(sessionService, never()).endAll(any(), anyLong(), anyString());

        signIn(AccountType.USER, 2L, "SUPER_ADMIN", true, 10L);
        when(sessionService.endAll(eq(AccountType.USER), eq(7L), anyString())).thenReturn(1);
        mvc.perform(delete("/api/auth/users/USER/7/sessions")).andExpect(status().isOk());
    }

    @Test
    void anUnknownAccountTypeIsABadRequest() throws Exception {
        signIn(AccountType.USER, 1L, "ADMIN", true, 9L);

        mvc.perform(delete("/api/auth/users/DISTRIBUTOR/7/sessions")).andExpect(status().isBadRequest());
    }

    private static User user(String role) {
        User user = new User();
        user.setRoleType(role);
        return user;
    }
}

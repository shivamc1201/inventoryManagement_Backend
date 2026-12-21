package com.nector.userservice.auth;

import com.nector.userservice.audit.AuditService;
import com.nector.userservice.exception.GlobalExceptionHandler;
import com.nector.userservice.repository.RoleFeaturePermissionRepository;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The filter, the interceptor and the error response together, without a database. */
@ExtendWith(MockitoExtension.class)
class AccessFlowTest {

    @RestController
    static class Routes {
        @GetMapping("/api/staff-only/{id}")
        String staffOnly(@PathVariable Long id) {
            return CurrentActor.staffUsernameOr("anonymous");
        }

        @GetMapping("/api/order/tracking")
        String open() {
            return CurrentActor.staffUsernameOr("anonymous");
        }
    }

    @Mock
    private SessionService sessions;
    @Mock
    private RoleFeaturePermissionRepository permissions;
    @Mock
    private AuditService audit;

    private MockMvc mvc(boolean enforce) {
        var interceptor = new RouteAccessInterceptor(
                new RouteAccessPolicy(permissions), new AccessEnforcement(enforce), audit);
        Filter clearContext = (request, response, chain) -> {
            try {
                chain.doFilter(request, response);
            } finally {
                SecurityContextHolder.clearContext();
            }
        };
        return MockMvcBuilders.standaloneSetup(new Routes())
                .setControllerAdvice(new GlobalExceptionHandler())
                .addInterceptors(interceptor)
                .addFilters(clearContext, new SessionAuthFilter(sessions))
                .build();
    }

    private void liveToken() {
        when(sessions.resolve("good")).thenReturn(Optional.of(
                new AuthPrincipal(AccountType.USER, 7L, "asha", "Asha", "ADMIN", true, 1L)));
    }

    @Test
    void openRouteWorksWithNoTokenAndWithTheAppsBearerNull() throws Exception {
        MockMvc mvc = mvc(true);

        mvc.perform(get("/api/order/tracking")).andExpect(status().isOk());
        mvc.perform(get("/api/order/tracking").header("Authorization", "Bearer null"))
                .andExpect(status().isOk());
        verifyNoInteractions(sessions);
    }

    @Test
    void openRouteStillWorksWithADeadToken() throws Exception {
        when(sessions.resolve("old")).thenReturn(Optional.empty());

        mvc(true).perform(get("/api/order/tracking").header("Authorization", "Bearer old"))
                .andExpect(status().isOk())
                .andExpect(content().string("anonymous"));
    }

    @Test
    void enforcedStaffRouteRefusesMissingAndDeadTokens() throws Exception {
        when(sessions.resolve("old")).thenReturn(Optional.empty());
        MockMvc mvc = mvc(true);

        mvc.perform(get("/api/staff-only/3"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
        mvc.perform(get("/api/staff-only/3").header("Authorization", "Bearer old"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_EXPIRED"));
    }

    @Test
    void liveTokenIdentifiesTheCaller() throws Exception {
        liveToken();

        mvc(true).perform(get("/api/staff-only/3").header("Authorization", "Bearer good"))
                .andExpect(status().isOk())
                .andExpect(content().string("asha"));
    }

    @Test
    void withoutEnforcementTheCallGoesThrough() throws Exception {
        mvc(false).perform(get("/api/staff-only/3"))
                .andExpect(status().isOk())
                .andExpect(content().string("anonymous"));
    }
}

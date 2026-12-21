package com.nector.userservice.auth;

import com.nector.userservice.audit.AuditContext;
import com.nector.userservice.audit.AuditService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

/** Applies {@link RouteAccessPolicy} to the controller route that Spring matched. */
@Component
@RequiredArgsConstructor
public class RouteAccessInterceptor implements HandlerInterceptor {

    private final RouteAccessPolicy policy;
    private final AccessEnforcement enforcement;
    private final AuditService auditService;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (!(handler instanceof HandlerMethod) || pattern == null || "OPTIONS".equals(request.getMethod())
                || "/error".equals(pattern.toString())) {
            return true;
        }
        String route = RouteAccessPolicy.route(request.getMethod(), pattern.toString());
        AuditContext audit = AuditContext.current();
        if (audit != null) {
            audit.identify(route, policy.classify(route), CurrentActor.get().orElse(null));
        }
        try {
            switch (policy.check(route, CurrentActor.get().orElse(null))) {
                case AUTH_REQUIRED -> {
                    boolean badToken = request.getAttribute(SessionAuthFilter.BAD_TOKEN_ATTRIBUTE) != null;
                    enforcement.refuse(401, badToken ? "SESSION_EXPIRED" : "AUTH_REQUIRED", "Please sign in again.");
                }
                case FORBIDDEN -> enforcement.refuse(403, "FORBIDDEN", "You do not have access to this action.");
                case ALLOW -> {
                }
            }
        } catch (AccessRefusedException refused) {
            // preHandle throwing means afterCompletion will not run for this interceptor
            auditService.recordRequestOutcome(refused.getStatus(), null);
            throw refused;
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                Exception failure) {
        if (handler instanceof HandlerMethod) {
            auditService.recordRequestOutcome(response.getStatus(), failure);
        }
    }
}

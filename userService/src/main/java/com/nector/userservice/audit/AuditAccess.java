package com.nector.userservice.audit;

import com.nector.userservice.auth.AccessRefusedException;
import com.nector.userservice.auth.AuthPrincipal;
import com.nector.userservice.auth.CurrentActor;
import com.nector.userservice.auth.SessionAuthFilter;
import com.nector.userservice.common.RoleFeatureMapping;
import com.nector.userservice.common.features.Features;
import com.nector.userservice.repository.RoleFeaturePermissionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Who may read the audit trail. Unlike the route rules, this is enforced from the start: the audit API is new, so
 * no existing screen depends on it staying open, and what it returns is sensitive.
 */
@Component
@RequiredArgsConstructor
public class AuditAccess {

    private final RoleFeaturePermissionRepository permissions;

    /** ADMIN and SUPER_ADMIN, or a web user who was granted the Audit Logs feature. */
    public AuthPrincipal requireViewer() {
        AuthPrincipal actor = requireStaff();
        if (actor.admin()) {
            return actor;
        }
        boolean granted = permissions.findByUserIdAndFeatureId(actor.accountId(),
                RoleFeatureMapping.getFeatureId(Features.AUDIT_LOGS)).stream()
                .anyMatch(p -> Boolean.TRUE.equals(p.getCanRead()) || Boolean.TRUE.equals(p.getCanUpdate()));
        if (!granted) {
            throw new AccessRefusedException(403, "FORBIDDEN", "You do not have access to the audit logs.");
        }
        return actor;
    }

    public AuthPrincipal requireStaff() {
        AuthPrincipal actor = CurrentActor.get().orElseThrow(
                () -> new AccessRefusedException(401, sessionEnded() ? "SESSION_EXPIRED" : "AUTH_REQUIRED",
                        "Please sign in again."));
        if (!actor.isStaff()) {
            throw new AccessRefusedException(403, "FORBIDDEN", "You do not have access to the audit logs.");
        }
        return actor;
    }
    /** The request carried a token the server no longer accepts (expired, signed out, or revoked). */
    private static boolean sessionEnded() {
        var attributes = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        return attributes != null && attributes.getAttribute(SessionAuthFilter.BAD_TOKEN_ATTRIBUTE,
                org.springframework.web.context.request.RequestAttributes.SCOPE_REQUEST) != null;
    }
}

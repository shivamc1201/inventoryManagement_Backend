package com.nector.userservice.audit;

import com.nector.userservice.auth.AuthPrincipal;

/** Who an audit event is recorded against. Copied into the row so it survives the account being deleted. */
public record ActorInfo(String type, Long id, String username, String name, String role, Long sessionId) {

    public static final String USER = "USER";
    public static final String SALESPERSON = "SALESPERSON";
    public static final String SYSTEM = "SYSTEM";
    public static final String ANONYMOUS = "ANONYMOUS";

    public static ActorInfo of(AuthPrincipal principal) {
        return new ActorInfo(principal.accountType().name(), principal.accountId(), principal.username(),
                principal.name(), principal.role(), principal.sessionId());
    }

    public static ActorInfo system() {
        return new ActorInfo(SYSTEM, null, "system", "System", null, null);
    }

    public static ActorInfo anonymous(String attemptedUsername) {
        return new ActorInfo(ANONYMOUS, null, attemptedUsername, null, null, null);
    }
}

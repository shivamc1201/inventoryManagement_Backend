package com.nector.userservice.auth;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;

/**
 * The signed-in account of the current request. Endpoints that used to take the actor from the client
 * prefer this, and fall back to the client's value only while a request carries no session.
 */
public final class CurrentActor {

    private CurrentActor() {
    }

    public static Optional<AuthPrincipal> get() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getPrincipal() instanceof AuthPrincipal principal
                ? Optional.of(principal)
                : Optional.empty();
    }

    // These record a staff account. A salesperson's username or id would be read as some other row in users.

    public static String staffUsernameOr(String clientValue) {
        return get().filter(AuthPrincipal::isStaff).map(AuthPrincipal::username).orElse(clientValue);
    }

    public static Long staffIdOr(Long clientValue) {
        return get().filter(AuthPrincipal::isStaff).map(AuthPrincipal::accountId).orElse(clientValue);
    }
}

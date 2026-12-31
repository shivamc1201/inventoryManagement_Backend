package com.nector.userservice.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Establishes who is calling. It never refuses a request; {@link RouteAccessInterceptor} decides that.
 * Not a component, so it runs only inside the security chain.
 */
@RequiredArgsConstructor
@Slf4j
public class SessionAuthFilter extends OncePerRequestFilter {

    /** Set when a token was sent that no longer (or never) belonged to a session. */
    public static final String BAD_TOKEN_ATTRIBUTE = SessionAuthFilter.class.getName() + ".badToken";

    private final SessionService sessionService;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String token = bearerToken(request);
        if (token != null) {
            try {
                sessionService.resolve(token).ifPresentOrElse(
                        SessionAuthFilter::signIn,
                        () -> request.setAttribute(BAD_TOKEN_ATTRIBUTE, true));
            } catch (RuntimeException e) {
                // A session lookup failure must not take down routes that need no login.
                log.error("Session lookup failed", e);
            }
        }
        chain.doFilter(request, response);
    }

    /** The app sends "Bearer null" for accounts that have no token, so that counts as no token. */
    static String bearerToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            return null;
        }
        String token = header.substring(7).trim();
        return token.isEmpty() || "null".equals(token) || "undefined".equals(token) ? null : token;
    }

    private static void signIn(AuthPrincipal principal) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + principal.role()))));
        SecurityContextHolder.setContext(context);
    }
}

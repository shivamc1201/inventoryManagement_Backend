package com.nector.userservice.audit;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/** Gives every request an id, and notes its IP address and device, for the audit trail. */
@Component("auditRequestContextFilter")
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RequestContextFilter extends OncePerRequestFilter {

    private final boolean trustForwardedHeaders;

    /**
     * Behind a proxy the socket address is the proxy's. Turn this on only when every request really passes through
     * a proxy you control, because otherwise a caller can write any address into the audit trail.
     */
    public RequestContextFilter(@Value("${app.audit.trust-forwarded-headers:false}") boolean trustForwardedHeaders) {
        this.trustForwardedHeaders = trustForwardedHeaders;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String requestId = UUID.randomUUID().toString();
        AuditContext.set(new AuditContext(requestId, clientIp(request), limit(request.getHeader("User-Agent"), 500),
                request.getMethod(), request.getRequestURI()));
        response.setHeader("X-Request-Id", requestId);
        try {
            chain.doFilter(request, response);
        } finally {
            AuditContext.clear();
        }
    }

    private String clientIp(HttpServletRequest request) {
        if (trustForwardedHeaders) {
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                return limit(forwarded.split(",")[0].trim(), 45);
            }
        }
        return limit(request.getRemoteAddr(), 45);
    }

    static String limit(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}

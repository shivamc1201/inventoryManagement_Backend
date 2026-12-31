package com.nector.userservice.audit;

import com.nector.userservice.auth.AuthPrincipal;
import com.nector.userservice.auth.RouteAccessPolicy.AccessClass;

import java.util.concurrent.atomic.AtomicInteger;

/** What is known about the request being served: set by the request filter, completed by the access interceptor. */
public final class AuditContext {

    private static final ThreadLocal<AuditContext> CURRENT = new ThreadLocal<>();

    final String requestId;
    final String ip;
    final String userAgent;
    final String httpMethod;
    volatile String route;
    volatile AccessClass routeClass;
    volatile AuthPrincipal principal;
    final AtomicInteger eventsWritten = new AtomicInteger();

    AuditContext(String requestId, String ip, String userAgent, String httpMethod, String route) {
        this.requestId = requestId;
        this.ip = ip;
        this.userAgent = userAgent;
        this.httpMethod = httpMethod;
        this.route = route;
    }

    public static AuditContext current() {
        return CURRENT.get();
    }

    /** The caller's address as the audit log sees it (the real client when forwarded headers are trusted). */
    public static String clientIp() {
        AuditContext context = CURRENT.get();
        return context == null ? null : context.ip;
    }

    static void set(AuditContext context) {
        CURRENT.set(context);
    }

    static void clear() {
        CURRENT.remove();
    }

    /** Lets work handed to another thread (for example an @Async method) keep the request it belongs to. */
    public static Runnable wrap(Runnable task) {
        AuditContext captured = current();
        return () -> {
            AuditContext previous = current();
            if (captured != null) {
                set(captured);
            }
            try {
                task.run();
            } finally {
                if (previous != null) {
                    set(previous);
                } else {
                    clear();
                }
            }
        };
    }

    public void identify(String route, AccessClass routeClass, AuthPrincipal principal) {
        this.route = route;
        this.routeClass = routeClass;
        this.principal = principal;
    }

    public String requestId() {
        return requestId;
    }

    public String route() {
        return route;
    }

    public String httpMethod() {
        return httpMethod;
    }

    public AccessClass routeClass() {
        return routeClass;
    }

    public int eventsWritten() {
        return eventsWritten.get();
    }
}

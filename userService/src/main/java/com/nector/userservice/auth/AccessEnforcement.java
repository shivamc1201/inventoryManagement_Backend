package com.nector.userservice.auth;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * What happens when a call breaks an access rule. While app.security.enforce is false (the default) the call
 * goes through and is logged; when true it is refused. Set it with the APP_SECURITY_ENFORCE environment variable.
 */
@Component
@Slf4j
public class AccessEnforcement {

    private final boolean enforce;

    public AccessEnforcement(@Value("${app.security.enforce:false}") boolean enforce) {
        this.enforce = enforce;
    }

    public void refuse(int status, String code, String message) {
        HttpServletRequest request =
                RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                        ? attributes.getRequest() : null;
        log.warn("access-check {}: {} {} code={} account={} userAgent={} appVersion={}",
                enforce ? "rejected" : "would reject",
                request == null ? "-" : request.getMethod(),
                request == null ? "-" : clean(request.getRequestURI()),
                code,
                CurrentActor.get().map(a -> a.accountType() + ":" + a.username()).orElse("none"),
                request == null ? "-" : clean(request.getHeader("User-Agent")),
                request == null ? "-" : clean(request.getHeader("X-App-Version")));
        if (enforce) {
            throw new AccessRefusedException(status, code, message);
        }
    }

    /** Keeps client-supplied text from forging extra log lines. */
    private static String clean(String value) {
        return value == null ? "-" : value.replaceAll("[\\r\\n\\t]", " ");
    }
}

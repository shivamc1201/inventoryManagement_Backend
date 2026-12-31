package com.nector.userservice.auth;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Closes sessions whose owner never signed out (browser closed, phone lost) and records them as expired.
 * The time recorded is when the sweep noticed, not the moment the session stopped being usable.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class SessionExpirySweep {

    private final SessionService sessionService;

    @Scheduled(initialDelayString = "PT2M", fixedDelayString = "PT10M")
    public void run() {
        try {
            int ended = sessionService.sweepExpired();
            if (ended > 0) {
                log.info("Ended {} expired session(s)", ended);
            }
        } catch (RuntimeException e) {
            log.error("Session expiry sweep failed", e);
        }
    }
}

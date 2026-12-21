package com.nector.userservice.auth;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Slows down password guessing and floods of sign-in and refresh calls. Kept in memory, so it counts per server
 * instance and starts over when the server restarts.
 * <p>
 * An account is locked for a growing time after repeated wrong passwords (30 seconds after the fifth, doubling to
 * 15 minutes), whatever address the guesses come from. An address is locked for 10 minutes after 30 wrong passwords.
 * Both reset on a correct password.
 */
@Component
public class LoginThrottle {

    static final int USER_FAILURES = 5;
    static final int IP_FAILURES = 30;
    static final Duration FAILURE_WINDOW = Duration.ofMinutes(15);
    static final Duration FIRST_LOCK = Duration.ofSeconds(30);
    static final Duration MAX_LOCK = Duration.ofMinutes(15);
    static final Duration IP_LOCK = Duration.ofMinutes(10);
    private static final int PRUNE_ABOVE = 5000;

    private static final class Failures {
        final Deque<Instant> times = new ArrayDeque<>();
        Instant lockedUntil = Instant.MIN;
    }

    private final Clock clock;
    private final Map<String, Failures> byAccount = new HashMap<>();
    private final Map<String, Failures> byAddress = new HashMap<>();
    private final Map<String, Deque<Instant>> calls = new HashMap<>();

    public LoginThrottle() {
        this(Clock.systemUTC());
    }

    LoginThrottle(Clock clock) {
        this.clock = clock;
    }

    /** Refuses with 429 while the account or the address is locked. */
    public synchronized void checkAllowed(String username, String ip) {
        Instant now = clock.instant();
        Instant until = Instant.MIN;
        Failures account = byAccount.get(key(username));
        if (account != null && account.lockedUntil.isAfter(until)) {
            until = account.lockedUntil;
        }
        Failures address = ip == null ? null : byAddress.get(ip);
        if (address != null && address.lockedUntil.isAfter(until)) {
            until = address.lockedUntil;
        }
        if (until.isAfter(now)) {
            long seconds = Math.max(1, Duration.between(now, until).toSeconds() + 1);
            throw new AccessRefusedException(429, "TOO_MANY_ATTEMPTS",
                    "Too many sign-in attempts. Try again in " + seconds + " seconds.");
        }
    }

    public synchronized void recordFailure(String username, String ip) {
        Instant now = clock.instant();
        prune(now);
        Failures account = byAccount.computeIfAbsent(key(username), k -> new Failures());
        int count = add(account, now);
        if (count >= USER_FAILURES) {
            long doublings = Math.min(count - USER_FAILURES, 10);
            Duration lock = FIRST_LOCK.multipliedBy(1L << doublings);
            account.lockedUntil = now.plus(lock.compareTo(MAX_LOCK) > 0 ? MAX_LOCK : lock);
        }
        if (ip != null) {
            Failures address = byAddress.computeIfAbsent(ip, k -> new Failures());
            if (add(address, now) >= IP_FAILURES) {
                address.lockedUntil = now.plus(IP_LOCK);
            }
        }
    }

    public synchronized void recordSuccess(String username, String ip) {
        byAccount.remove(key(username));
        if (ip != null) {
            byAddress.remove(ip);
        }
    }

    /** True while the caller is within `max` calls per `window`; counts the call. */
    public synchronized boolean allow(String bucket, String ip, int max, Duration window) {
        Instant now = clock.instant();
        Deque<Instant> times = calls.computeIfAbsent(bucket + "|" + ip, k -> new ArrayDeque<>());
        while (!times.isEmpty() && times.peekFirst().isBefore(now.minus(window))) {
            times.pollFirst();
        }
        if (times.size() >= max) {
            return false;
        }
        times.addLast(now);
        return true;
    }

    private static int add(Failures failures, Instant now) {
        while (!failures.times.isEmpty() && failures.times.peekFirst().isBefore(now.minus(FAILURE_WINDOW))) {
            failures.times.pollFirst();
        }
        failures.times.addLast(now);
        return failures.times.size();
    }

    private void prune(Instant now) {
        if (byAccount.size() + byAddress.size() + calls.size() < PRUNE_ABOVE) {
            return;
        }
        Instant cutoff = now.minus(FAILURE_WINDOW);
        byAccount.values().removeIf(f -> f.times.isEmpty() || (f.times.peekLast().isBefore(cutoff) && !f.lockedUntil.isAfter(now)));
        byAddress.values().removeIf(f -> f.times.isEmpty() || (f.times.peekLast().isBefore(cutoff) && !f.lockedUntil.isAfter(now)));
        calls.values().removeIf(times -> times.isEmpty() || times.peekLast().isBefore(now.minus(Duration.ofMinutes(5))));
    }

    private static String key(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }
}

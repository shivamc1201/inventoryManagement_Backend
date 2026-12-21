package com.nector.userservice.auth;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LoginThrottleTest {

    private static final class MovingClock extends Clock {
        Instant now = Instant.parse("2026-12-21T10:00:00Z");

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final MovingClock clock = new MovingClock();
    private final LoginThrottle throttle = new LoginThrottle(clock);

    private void fail(String user, String ip, int times) {
        for (int i = 0; i < times; i++) {
            throttle.recordFailure(user, ip);
        }
    }

    @Test
    void fourWrongPasswordsDoNotLockTheFifthLocks() {
        fail("asha", "1.1.1.1", 4);
        assertThatCode(() -> throttle.checkAllowed("asha", "1.1.1.1")).doesNotThrowAnyException();

        fail("asha", "1.1.1.1", 1);
        assertThatThrownBy(() -> throttle.checkAllowed("asha", "2.2.2.2"))
                .isInstanceOfSatisfying(AccessRefusedException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(429);
                    assertThat(e.getCode()).isEqualTo("TOO_MANY_ATTEMPTS");
                });
    }

    @Test
    void theLockEndsAndGrowsWithEachFurtherFailure() {
        fail("asha", null, 5);
        clock.now = clock.now.plusSeconds(31);
        assertThatCode(() -> throttle.checkAllowed("asha", null)).doesNotThrowAnyException();

        fail("asha", null, 1);                       // sixth: 60 seconds
        clock.now = clock.now.plusSeconds(45);
        assertThatThrownBy(() -> throttle.checkAllowed("asha", null)).isInstanceOf(AccessRefusedException.class);
        clock.now = clock.now.plusSeconds(20);
        assertThatCode(() -> throttle.checkAllowed("asha", null)).doesNotThrowAnyException();
    }

    @Test
    void theLockNeverPassesFifteenMinutes() {
        fail("asha", null, 40);

        clock.now = clock.now.plus(Duration.ofMinutes(16));
        assertThatCode(() -> throttle.checkAllowed("asha", null)).doesNotThrowAnyException();
    }

    @Test
    void aCorrectPasswordClearsTheCount() {
        fail("asha", "1.1.1.1", 4);
        throttle.recordSuccess("asha", "1.1.1.1");
        fail("asha", "1.1.1.1", 4);

        assertThatCode(() -> throttle.checkAllowed("asha", "1.1.1.1")).doesNotThrowAnyException();
    }

    @Test
    void usernamesAreComparedWithoutRegardToCaseAndOneAccountDoesNotLockAnother() {
        fail("Asha", null, 5);

        assertThatThrownBy(() -> throttle.checkAllowed("ASHA", null)).isInstanceOf(AccessRefusedException.class);
        assertThatCode(() -> throttle.checkAllowed("ravi", null)).doesNotThrowAnyException();
    }

    @Test
    void anAddressWithManyWrongPasswordsIsLockedWhoeverTheyTry() {
        for (int i = 0; i < LoginThrottle.IP_FAILURES; i++) {
            throttle.recordFailure("user" + i, "9.9.9.9");
        }

        assertThatThrownBy(() -> throttle.checkAllowed("someone-new", "9.9.9.9"))
                .isInstanceOf(AccessRefusedException.class);
        assertThatCode(() -> throttle.checkAllowed("someone-new", "8.8.8.8")).doesNotThrowAnyException();
    }

    @Test
    void callsAreLimitedPerWindowAndPerAddress() {
        for (int i = 0; i < 3; i++) {
            assertThat(throttle.allow("refresh", "1.1.1.1", 3, Duration.ofMinutes(1))).isTrue();
        }
        assertThat(throttle.allow("refresh", "1.1.1.1", 3, Duration.ofMinutes(1))).isFalse();
        assertThat(throttle.allow("refresh", "2.2.2.2", 3, Duration.ofMinutes(1))).isTrue();
        assertThat(throttle.allow("login", "1.1.1.1", 3, Duration.ofMinutes(1))).isTrue();

        clock.now = clock.now.plusSeconds(61);
        assertThat(throttle.allow("refresh", "1.1.1.1", 3, Duration.ofMinutes(1))).isTrue();
    }
}

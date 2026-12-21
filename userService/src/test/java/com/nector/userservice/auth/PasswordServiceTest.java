package com.nector.userservice.auth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class PasswordServiceTest {

    @Mock
    private JdbcTemplate jdbc;

    private PasswordService passwords() {
        return new PasswordService(jdbc);
    }

    @Test
    void storesABcryptHashThatMatchesOnlyTheRightPassword() {
        PasswordService service = passwords();
        String stored = service.hash("Sup3r-secret");

        assertThat(stored).isNotEqualTo("Sup3r-secret").startsWith("$2").hasSize(60);
        assertThat(service.isHashed(stored)).isTrue();
        assertThat(service.matches("Sup3r-secret", stored)).isTrue();
        assertThat(service.matches("sup3r-secret", stored)).isFalse();
        assertThat(service.matches("", stored)).isFalse();
        assertThat(service.matches(null, stored)).isFalse();
    }

    @Test
    void twoHashesOfTheSamePasswordDiffer() {
        PasswordService service = passwords();

        assertThat(service.hash("same-value")).isNotEqualTo(service.hash("same-value"));
    }

    @Test
    void anOldPlainValueStillMatchesUntilItIsUpgraded() {
        PasswordService service = passwords();

        assertThat(service.isHashed("old-plain")).isFalse();
        assertThat(service.matches("old-plain", "old-plain")).isTrue();
        assertThat(service.matches("other", "old-plain")).isFalse();
        assertThat(service.matches("old-plain", null)).isFalse();
    }

    @Test
    void anOverlongPasswordIsRefusedRatherThanCutShort() {
        PasswordService service = passwords();
        String tooLong = "x".repeat(73);

        assertThatThrownBy(() -> service.hash(tooLong)).isInstanceOf(IllegalArgumentException.class);
        assertThat(service.matches(tooLong, service.hash("x".repeat(72)))).isFalse();
        assertThatThrownBy(() -> service.hash("")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void upgradeRewritesOnlyAPlainValue() {
        PasswordService service = passwords();

        service.upgrade(PasswordService.AccountTable.USERS, 7L, "old-plain", "old-plain");
        verify(jdbc).update(eq("UPDATE users SET password = ? WHERE id = ? AND password = ?"),
                any(String.class), eq(7L), eq("old-plain"));

        service.upgrade(PasswordService.AccountTable.USERS, 8L, "pw", service.hash("pw"));
        verify(jdbc, never()).update(any(String.class), any(), eq(8L), any());
    }
}

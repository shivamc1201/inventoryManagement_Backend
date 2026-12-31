package com.nector.userservice.auth;

import com.nector.userservice.interceptors.distributor.model.Distributor;
import com.nector.userservice.interceptors.distributor.repository.DistributorRepository;
import com.nector.userservice.interceptors.forgotPassword.impl.ForgotPasswordServiceImpl;
import com.nector.userservice.interceptors.forgotPassword.model.ForgotPasswordRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ForgotPasswordScopeTest {

    @Mock
    private DistributorRepository distributors;
    @Spy
    private PasswordService passwords = new PasswordService(null);

    @InjectMocks
    private ForgotPasswordServiceImpl service;

    private static ForgotPasswordRequest newPassword() {
        ForgotPasswordRequest request = new ForgotPasswordRequest();
        request.setNewPassword("next-value-1");
        request.setConfirmPassword("next-value-1");
        return request;
    }

    @Test
    void distributorCanStillReset() {
        Distributor distributor = new Distributor();
        distributor.setPassword("previous-value");
        when(distributors.findByUsername("dist")).thenReturn(Optional.of(distributor));

        service.processForgotPassword("dist", newPassword());

        assertThat(distributor.getPassword()).isNotEqualTo("next-value-1").startsWith("$2");
        assertThat(passwords.matches("next-value-1", distributor.getPassword())).isTrue();
        verify(distributors).save(distributor);
    }

    @Test
    void anyOtherUsernameIsSentToAnAdministrator() {
        when(distributors.findByUsername("admin")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.processForgotPassword("admin", newPassword()))
                .hasMessageContaining("Ask your administrator");
        verify(distributors, never()).save(org.mockito.ArgumentMatchers.any());
    }
}

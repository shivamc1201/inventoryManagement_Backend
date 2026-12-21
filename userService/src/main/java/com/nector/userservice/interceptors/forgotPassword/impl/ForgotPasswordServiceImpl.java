package com.nector.userservice.interceptors.forgotPassword.impl;

import com.nector.userservice.interceptors.distributor.repository.DistributorRepository;
import com.nector.userservice.interceptors.forgotPassword.model.ForgotPasswordRequest;
import com.nector.userservice.interceptors.forgotPassword.model.ForgotPasswordResponse;
import com.nector.userservice.interceptors.forgotPassword.service.ForgotPasswordService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class ForgotPasswordServiceImpl implements ForgotPasswordService {

    private final DistributorRepository distributorRepository;
    private final com.nector.userservice.auth.PasswordService passwords;

    @Override
    public ForgotPasswordResponse processForgotPassword(String username, ForgotPasswordRequest request) {
        log.info("Processing forgot password for username: {}", username);

        if (!request.getNewPassword().equals(request.getConfirmPassword())) {
            throw new RuntimeException("New password and confirm password do not match");
        }

        // Only distributors reset their own password here: this request carries no proof of identity, so staff and
        // salesperson passwords are set by an administrator. The same answer is given for unknown usernames.
        var distributor = distributorRepository.findByUsername(username)
                .orElseThrow(() -> new RuntimeException(
                        "Password reset is not available for this username. Ask your administrator."));

        if (passwords.matches(request.getNewPassword(), distributor.getPassword())) {
            throw new RuntimeException("New password cannot be same as old password");
        }
        distributor.setPassword(passwords.hash(request.getNewPassword()));
        distributorRepository.save(distributor);
        log.info("Password updated successfully for distributor: {}", username);
        return new ForgotPasswordResponse("Password updated successfully", username, "SUCCESS");
    }
}

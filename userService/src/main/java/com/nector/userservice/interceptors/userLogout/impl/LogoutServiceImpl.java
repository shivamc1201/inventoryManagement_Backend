package com.nector.userservice.interceptors.userLogout.impl;

import com.nector.userservice.audit.AuditEvent;
import com.nector.userservice.audit.AuditService;
import com.nector.userservice.auth.AccountType;
import com.nector.userservice.auth.AuthPrincipal;
import com.nector.userservice.auth.CurrentActor;
import com.nector.userservice.auth.SessionService;
import com.nector.userservice.interceptors.userLogout.model.LogoutRequest;
import com.nector.userservice.interceptors.userLogout.model.LogoutResponse;
import com.nector.userservice.interceptors.userLogout.service.LogoutService;
import com.nector.userservice.model.User;
import com.nector.userservice.repository.UserRepository;
// import com.nector.userservice.service.JwtService; // JWT disabled
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class LogoutServiceImpl implements LogoutService {
    
    private final UserRepository userRepository;
    private final SessionService sessionService;
    private final AuditService auditService;
    // private final JwtService jwtService; // JWT disabled

    @Override
    public LogoutResponse logoutUser(LogoutRequest request) {
        log.info("Entering logoutUser() for token");

        // With a session, the Authorization header says which login is ending; the body is ignored.
        AuthPrincipal actor = CurrentActor.get().orElse(null);
        if (actor != null) {
            return endSession(actor);
        }

        // No login to end (distributors have none, and an expired one is already over). Nothing is changed for a
        // bare username: anyone could send one, so it must not switch another account's state.
        log.info("Exiting logoutUser() - no session to end");
        return new LogoutResponse("Logout successful", "LOGGED_OUT");
    }

    @Override
    public LogoutResponse logoutWithRefreshToken(String refreshToken) {
        sessionService.endByRefreshToken(refreshToken).ifPresent(session -> {
            if (session.getAccountType() == AccountType.USER
                    && !sessionService.hasActiveSession(AccountType.USER, session.getUserId())) {
                userRepository.findById(session.getUserId()).ifPresent(user -> {
                    user.setLoggedIn(false);
                    userRepository.save(user);
                });
            }
        });
        return new LogoutResponse("Logout successful", "LOGGED_OUT");
    }

    private LogoutResponse endSession(AuthPrincipal actor) {
        sessionService.end(actor.sessionId(), "LOGOUT");
        auditService.record(AuditEvent.of("AUTH.LOGOUT").description("Signed out"));
        if (actor.isStaff() && !sessionService.hasActiveSession(actor.accountType(), actor.accountId())) {
            userRepository.findById(actor.accountId()).ifPresent(user -> {
                user.setLoggedIn(false);
                userRepository.save(user);
            });
        }
        log.info("Exiting logoutUser() - Logout successful for username: {}", actor.username());
        return new LogoutResponse("Logout successful", "LOGGED_OUT");
    }
}
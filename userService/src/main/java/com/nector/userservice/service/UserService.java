package com.nector.userservice.service;

import com.nector.userservice.audit.AuditService;
import com.nector.userservice.audit.AuditEvent;
import com.nector.userservice.auth.AccountType;
import com.nector.userservice.auth.SessionService;
import com.nector.userservice.common.UserStatus;
import com.nector.userservice.common.UserUpdateRequest;
import com.nector.userservice.model.User;
import com.nector.userservice.repository.RoleRepository;
import com.nector.userservice.repository.UserRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Slf4j
public class UserService {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final SessionService sessionService;
    private final AuditService auditService;
    private final com.nector.userservice.auth.PasswordService passwords;

    @Transactional
    public User updateUser(Long userId, UserUpdateRequest req) {
        log.info("Entering updateUser() for userId: {}", userId);

        User user = userRepository.findById(userId)
                .orElseThrow(() -> {
                    log.warn("Exiting updateUser() - User not found: {}", userId);
                    return new EntityNotFoundException("User not found");
                });

        String oldPassword = user.getPassword();
        String oldRoleType = user.getRoleType();
        UserStatus oldStatus = user.getStatus();

        Optional.ofNullable(req.getUsername()).ifPresent(user::setUsername);
        Optional.ofNullable(req.getEmail()).ifPresent(user::setEmail);
        Optional.ofNullable(req.getStatus()).ifPresent(user::setStatus);
        Optional.ofNullable(req.getFirstName()).ifPresent(user::setFirstName);
        Optional.ofNullable(req.getLastName()).ifPresent(user::setLastName);
        Optional.ofNullable(req.getContactNo()).ifPresent(user::setContactNo);
        Optional.ofNullable(req.getAlternateContactNo()).ifPresent(user::setAlternateContactNo);
        Optional.ofNullable(req.getBloodGroup()).ifPresent(user::setBloodGroup);
        Optional.ofNullable(req.getCompleteAddress()).ifPresent(user::setCompleteAddress);
        Optional.ofNullable(req.getCity()).ifPresent(user::setCity);
        Optional.ofNullable(req.getDateOfBirth()).ifPresent(user::setDateOfBirth);
        Optional.ofNullable(req.getGender()).ifPresent(user::setGender);
        Optional.ofNullable(req.getCountry()).ifPresent(user::setCountry);
        Optional.ofNullable(req.getZip()).ifPresent(user::setZip);
        Optional.ofNullable(req.getEmployeeRollNo()).ifPresent(user::setEmployeeRollNo);
        Optional.ofNullable(req.getRoleType()).ifPresent(roleType -> {
            if (!roleRepository.existsByRoleType(roleType)) {
                throw new IllegalArgumentException("Invalid role type: " + roleType);
            }
            user.setRoleType(roleType);
        });
        // A blank password means "keep the current one". Passwords are stored as hashes.
        boolean[] passwordChanged = {false};
        Optional.ofNullable(req.getPassword()).filter(password -> !password.isBlank()).ifPresent(password -> {
            if (!passwords.matches(password, oldPassword)) {
                passwordChanged[0] = true;
            }
            user.setPassword(passwords.hash(password));
            user.setPasswordSetDate(java.time.LocalDateTime.now());
        });

        User updatedUser = userRepository.save(user);
        // The edit screen sends every field, so only a real change signs the user out.
        boolean roleChanged = !Objects.equals(oldRoleType, user.getRoleType());
        boolean deactivated = oldStatus != user.getStatus() && user.getStatus() != UserStatus.ACTIVE;
        if (passwordChanged[0] || roleChanged || deactivated) {
            sessionService.endAll(AccountType.USER, userId, "ACCOUNT_CHANGED");
        }
        auditService.record(AuditEvent.of("USERS.USER.UPDATE").entity("User", userId, user.getUsername())
                .description("Edited user " + user.getUsername()));
        log.info("Exiting updateUser() - User updated successfully for userId: {}", userId);
        return updatedUser;
    }

    @Transactional
    public User suspendUser(Long userId){
        log.info("Entering updateUser() for userId: {}", userId);

        User user = userRepository.findById(userId)
                .orElseThrow(() -> {
                    log.warn("Exiting updateUser() - User not found: {}", userId);
                    return new EntityNotFoundException("User not found");
                });
        user.setStatus(UserStatus.SUSPENDED);

        User updatedUser = userRepository.save(user);
        sessionService.endAll(AccountType.USER, userId, "ACCOUNT_SUSPENDED");
        auditService.record(AuditEvent.of("USERS.USER.SUSPEND").entity("User", userId, user.getUsername())
                .description("Suspended user " + user.getUsername()));
        log.info("Exiting updateUser() - User updated successfully for userId: {}", userId);
        return updatedUser;
    }

    @Transactional
    public void deleteUser(Long userId) {
        log.info("Entering deleteUser() for userId: {}", userId);
        
        if (!userRepository.existsById(userId)) {
            log.warn("Exiting deleteUser() - User not found: {}", userId);
            throw new EntityNotFoundException("User not found");
        }
        String deletedUsername = userRepository.findById(userId).map(User::getUsername).orElse(null);
        // Delete related records first
        userRepository.deleteUserApprovalsByUserId(userId);
        // Then delete the user
        userRepository.deleteById(userId);
        sessionService.endAll(AccountType.USER, userId, "ACCOUNT_DELETED");
        auditService.record(AuditEvent.of("USERS.USER.DELETE").entity("User", userId, deletedUsername)
                .description("Deleted user " + deletedUsername));
        log.info("Exiting deleteUser() - User deleted successfully for userId: {}", userId);
    }

    public User getUserByUsername(String username) {
        log.info("Entering getUserByUsername() for username: {}", username);
        
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> {
                    log.warn("Exiting getUserByUsername() - User not found: {}", username);
                    return new EntityNotFoundException("User not found with username: " + username);
                });
        
        log.info("Exiting getUserByUsername() - User found for username: {}", username);
        return user;
    }

}

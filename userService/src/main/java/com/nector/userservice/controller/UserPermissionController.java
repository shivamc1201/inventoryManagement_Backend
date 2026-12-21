package com.nector.userservice.controller;

import com.nector.userservice.auth.AccountGuard;
import com.nector.userservice.common.UserStatus;
import com.nector.userservice.common.UserUpdateRequest;
import com.nector.userservice.common.features.Features;
import com.nector.userservice.interceptors.userCreate.model.UserResponse;
import com.nector.userservice.model.User;
import com.nector.userservice.repository.UserRepository;
import com.nector.userservice.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.persistence.EntityNotFoundException;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/permissions")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "User Permissions", description = "APIs for managing user permissions and features")
public class UserPermissionController {

    private final UserRepository userRepository;
    private final UserService userService;
    private final AccountGuard accountGuard;

    @GetMapping("/all-features")
    @Operation(summary = "Get all features", description = "Retrieves all available features in the system")
    @ApiResponse(responseCode = "200", description = "Features retrieved successfully")
    public ResponseEntity<Map<String, Object>> getAllFeatures() {
        log.info("Entering getAllFeatures()");
        Map<String, Object> response = Map.of(
            "features", Arrays.stream(Features.values())
                .map(feature -> Map.of(
                    "name", feature.name(),
                    "displayName", feature.getDisplayName(),
                    "path", feature.getPath()
                ))
                .collect(Collectors.toList())
        );
        log.info("Exiting getAllFeatures() - returned {} features", Features.values().length);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/all-users")
    @Operation(summary = "Get all users", description = "Retrieves all users in the system")
    @ApiResponse(responseCode = "200", description = "Users retrieved successfully")
    public ResponseEntity<List<UserResponse>> getAllUsers() {
        log.info("Entering getAllUsers()");
        List<UserResponse> users = userRepository.findAll().stream()
            .filter(user -> !"SUPER_ADMIN".equals(user.getRoleType()))
            .map(this::mapToUserResponse)
            .collect(Collectors.toList());
        log.info("Exiting getAllUsers() - returned {} users", users.size());
        return ResponseEntity.ok(users);
    }

    @PatchMapping("/user_edit/{userId}")
    @Operation(summary = "Update user", description = "Updates user information and status")
    @ApiResponse(responseCode = "200", description = "User updated successfully")
    @ApiResponse(responseCode = "400", description = "Invalid input data")
    public ResponseEntity<?> updateUser(
            @PathVariable Long userId,
            @Valid @RequestBody UserUpdateRequest request) {
        log.info("Entering updateUser() for userId: {}", userId);
        accountGuard.checkStaffAccountChange(userId, request.getRoleType());
        try {
            User updatedUser = userService.updateUser(userId, request);
            log.info("Exiting updateUser() - updated user: {}", updatedUser.getUsername());
            return ResponseEntity.ok(
                    Map.of("message", "User updated successfully", "username", updatedUser.getUsername(),
                            "status", updatedUser.getStatus())
            );
        } catch (EntityNotFoundException e) {
            log.warn("Exiting updateUser() - userId: {} not found", userId);
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", e.getMessage()));
        } catch (IllegalArgumentException e) {
            log.warn("Exiting updateUser() - invalid input for userId: {}: {}", userId, e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/user_suspend/{userId}")
    @Operation(summary = "Suspend user", description = "Suspends a specific user")
    @ApiResponse(responseCode = "200", description = "User suspended successfully")
    public ResponseEntity<?> removalOfUser(@PathVariable Long userId) {
        log.info("Entering removalOfUser() - suspending userId: {}", userId);
        accountGuard.checkStaffAccountChange(userId, null);
        try {
            User updatedUser = userService.suspendUser(userId);
            log.info("Exiting removalOfUser() - suspended user: {}", updatedUser.getUsername());
            return ResponseEntity.ok(
                    Map.of("message", "User suspended successfully", "username", updatedUser.getUsername())
            );
        } catch (EntityNotFoundException e) {
            log.warn("Exiting removalOfUser() - userId: {} not found", userId);
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "User not found"));
        }
    }

    @DeleteMapping("/user_delete/{userId}")
    @Operation(summary = "Delete user", description = "Permanently deletes a user from the database")
    @ApiResponse(responseCode = "200", description = "User deleted successfully")
    @ApiResponse(responseCode = "404", description = "User not found")
    public ResponseEntity<?> deleteUser(@PathVariable Long userId) {
        log.info("Entering deleteUser() - permanently deleting userId: {}", userId);
        accountGuard.checkStaffAccountChange(userId, null);
        try {
            userService.deleteUser(userId);
            log.info("Exiting deleteUser() - deleted userId: {}", userId);
            return ResponseEntity.ok(Map.of("message", "User deleted successfully"));
        } catch (EntityNotFoundException e) {
            log.warn("Exiting deleteUser() - userId: {} not found", userId);
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "User not found"));
        } catch (DataIntegrityViolationException e) {
            log.warn("Exiting deleteUser() - cannot delete userId: {} due to related data", userId);
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", "Cannot delete user - user has related data"));
        }
    }

    private UserResponse mapToUserResponse(User savedUser) {
        UserResponse response = new UserResponse();
        response.setId(savedUser.getId());
        response.setUsername(savedUser.getUsername());
        response.setEmail(savedUser.getEmail());
        response.setFirstName(savedUser.getFirstName());
        response.setLastName(savedUser.getLastName());
        response.setStatus(savedUser.getStatus());
        response.setContactNo(savedUser.getContactNo());
        response.setAlternateContactNo(savedUser.getAlternateContactNo());
        response.setBloodGroup(savedUser.getBloodGroup());
        response.setCompleteAddress(savedUser.getCompleteAddress());
        response.setGender(savedUser.getGender());
        response.setCity(savedUser.getCity());
        response.setCountry(savedUser.getCountry());
        response.setZip(savedUser.getZip());
        response.setRoleType(savedUser.getRoleType());
        response.setDateOfBirth(savedUser.getDateOfBirth());
        response.setCreatedOn(savedUser.getCreatedOn());
        response.setLastLoginTime(savedUser.getLastLoginTime());
        response.setLoggedIn(savedUser.isLoggedIn());
        response.setPasswordSetDate(savedUser.getPasswordSetDate());
        response.setEmployeeRollNo(savedUser.getEmployeeRollNo());
        return response;
    }
}

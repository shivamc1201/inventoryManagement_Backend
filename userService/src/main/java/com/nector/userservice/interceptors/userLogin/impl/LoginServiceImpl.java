package com.nector.userservice.interceptors.userLogin.impl;

import com.nector.userservice.audit.ActorInfo;
import com.nector.userservice.audit.AuditEvent;
import com.nector.userservice.audit.AuditService;
import com.nector.userservice.audit.AuditContext;
import com.nector.userservice.auth.AccountType;
import com.nector.userservice.auth.LoginThrottle;
import com.nector.userservice.auth.PasswordService;
import com.nector.userservice.auth.PasswordService.AccountTable;
import com.nector.userservice.auth.SessionService;
import com.nector.userservice.common.BaseLoginResponse;
import com.nector.userservice.common.UserStatus;
import com.nector.userservice.common.features.Features;
import com.nector.userservice.dto.UserDetailsDTO;
import com.nector.userservice.interceptors.distributor.model.Distributor;
import com.nector.userservice.interceptors.distributor.model.DistributorLoginResponse;
import com.nector.userservice.interceptors.distributor.model.DistributorStatus;
import com.nector.userservice.interceptors.distributor.repository.DistributorRepository;
import com.nector.userservice.interceptors.userLogin.model.LoginRequest;
import com.nector.userservice.interceptors.userLogin.model.LoginResponse;
import com.nector.userservice.interceptors.userLogin.model.UnifiedLoginResponse;
import com.nector.userservice.interceptors.userLogin.model.FeaturePermissionDTO;
import com.nector.userservice.interceptors.userLogin.service.LoginService;
import com.nector.userservice.model.RoleFeaturePermission;
import com.nector.userservice.repository.RoleFeaturePermissionRepository;
import com.nector.userservice.model.Role;
import com.nector.userservice.model.User;
import com.nector.userservice.repository.UserRepository;
import com.nector.userservice.model.SalesPerson;
import com.nector.userservice.enums.SalesRole;
import com.nector.userservice.repository.SalesPersonRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import com.nector.userservice.common.RoleFeatureMapping;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class LoginServiceImpl implements LoginService {

    private final UserRepository userRepository;
    private final DistributorRepository distributorRepository;
    private final com.nector.userservice.chat.ChatTokens chatTokens;
    private final SalesPersonRepository salesPersonRepository;
    private final RoleFeaturePermissionRepository roleFeaturePermissionRepository;
    private final SessionService sessionService;
    private final AuditService auditService;
    private final PasswordService passwords;
    private final LoginThrottle throttle;

    /** The one message for an unknown username and a wrong password, so neither can be told from the other. */
    static final String BAD_CREDENTIALS = "Invalid username or password";

    // Only these get every feature automatically. Every other role, DISPATCH included, gets what User Rights grants.
    private static final Set<String> ADMIN_ROLES = Set.of("ADMIN", "SUPER_ADMIN");

    @Override
    public BaseLoginResponse authenticate(LoginRequest request) {
        log.info("Login attempt for {}", request.getUsername());
        throttle.checkAllowed(request.getUsername(), AuditContext.clientIp());

        Optional<Distributor> distOpt = distributorRepository.findByUsername(request.getUsername());
        if (distOpt.isPresent()) {
            return authenticateDistributor(distOpt.get(), request);
        }

        Optional<SalesPerson> salesPersonOpt = salesPersonRepository.findByUsername(request.getUsername());
        if (salesPersonOpt.isPresent()) {
            return authenticateSalesPersonFromTable(salesPersonOpt.get(), request);
        }

        Optional<User> userOpt = userRepository.findByUsername(request.getUsername());
        if (userOpt.isPresent()) {
            User user = userRepository.findByUsernameWithRolesAndPermissions(request.getUsername())
                    .orElse(userOpt.get());
            return authenticateNormalUser(user, request);
        }

        log.warn("Username not found {}", request.getUsername());
        passwords.spendTime(request.getPassword());
        throttle.recordFailure(request.getUsername(), AuditContext.clientIp());
        auditService.record(AuditEvent.of("AUTH.LOGIN_FAILED").asActor(ActorInfo.anonymous(request.getUsername()))
                .description("Sign-in failed: unknown username").failed("Unknown username"));
        throw new RuntimeException(BAD_CREDENTIALS);
    }

    private LoginResponse authenticateSalesPersonFromTable(SalesPerson salesPerson, LoginRequest request) {
        if (!passwords.matches(request.getPassword(), salesPerson.getPassword())) {
            throttle.recordFailure(request.getUsername(), AuditContext.clientIp());
            auditFailedLogin(request, AccountType.SALESPERSON, salesPerson.getId(), salesPerson.getName(), "Wrong password");
            throw new RuntimeException(BAD_CREDENTIALS);
        }
        // Only someone who knows the password is told the account is switched off.
        if (salesPerson.getStatus() != UserStatus.ACTIVE) {
            auditFailedLogin(request, AccountType.SALESPERSON, salesPerson.getId(), salesPerson.getName(), "Account inactive");
            throw new RuntimeException("Salesperson account inactive");
        }
        throttle.recordSuccess(request.getUsername(), AuditContext.clientIp());
        passwords.upgrade(AccountTable.SALES_PERSONS, salesPerson.getId(), request.getPassword(), salesPerson.getPassword());

        String roleType = convertSalesRoleToString(salesPerson.getRole());
        List<Object> featureDetails = getSalesPersonFeatures();
        Set<String> featureNames = getSalesPersonFeatureNames();

        log.info("Salesperson logged in: {}", request.getUsername());
        LoginResponse response = new LoginResponse(
                null, "Bearer", request.getUsername(),
                "Login successful for Salesperson " + request.getUsername(),
                roleType, salesPerson.getId(), featureDetails, featureNames, "LOGGED_IN");
        response.setName(salesPerson.getFirstName() + " " + salesPerson.getLastName());
        response.setToken(accessTokenOf(sessionService.start(AccountType.SALESPERSON, salesPerson.getId(),
                request.getUsername(), response.getName(), roleType)));
        return response;
    }

    private void auditFailedLogin(LoginRequest request, AccountType type, Long id, String name, String reason) {
        auditService.record(AuditEvent.of("AUTH.LOGIN_FAILED")
                .asActor(new ActorInfo(type.name(), id, request.getUsername(), name, null, null))
                .description("Sign-in failed for " + request.getUsername() + ": " + reason).failed(reason));
    }

    private String convertSalesRoleToString(SalesRole salesRole) {
        return switch (salesRole) {
            case NATIONAL_SALES_MGR  -> "NATIONAL_SALES_MGR";
            case STATE_SALES_MGR     -> "STATE_SALES_MGR";
            case ZONAL_SALES_MGR     -> "ZONAL_SALES_MGR";
            case REGIONAL_SALES_MGR  -> "REGIONAL_SALES_MGR";
            case AREA_SALES_MGR      -> "AREA_SALES_MGR";
            case SALES_OFFICER       -> "SALES_OFFICER";
            default                  -> "SALES_EXECUTIVE";
        };
    }

    private LoginResponse authenticateNormalUser(User user, LoginRequest request) {
        if (!passwords.matches(request.getPassword(), user.getPassword())) {
            throttle.recordFailure(request.getUsername(), AuditContext.clientIp());
            auditFailedLogin(request, AccountType.USER, user.getId(), user.getFirstName() + " " + user.getLastName(), "Wrong password");
            throw new RuntimeException(BAD_CREDENTIALS);
        }
        // Only someone who knows the password is told the account is switched off.
        if (user.getStatus() != UserStatus.ACTIVE) {
            auditFailedLogin(request, AccountType.USER, user.getId(), user.getFirstName() + " " + user.getLastName(), "Account inactive");
            throw new RuntimeException("Username inactive, Contact ADMIN");
        }
        throttle.recordSuccess(request.getUsername(), AuditContext.clientIp());
        passwords.upgrade(AccountTable.USERS, user.getId(), request.getPassword(), user.getPassword());

        user.setLoggedIn(true);
        user.setLastLoginTime(LocalDateTime.now());
        userRepository.save(user);

        log.info("[DEBUG] User: {}, userId: {}, roleType: {}", user.getUsername(), user.getId(), user.getRoleType());
        log.info("[DEBUG] user.getRoles() size: {}", user.getRoles().size());
        user.getRoles().forEach(r -> log.info("[DEBUG] Role entity: id={}, roleType={}, name={}", r.getId(), r.getRoleType(), r.getName()));

        Set<Features> features;
        boolean isAdmin = ADMIN_ROLES.contains(user.getRoleType()) ||
                user.getRoles().stream()
                        .map(Role::getRoleType)
                        .anyMatch(ADMIN_ROLES::contains);

        log.info("[DEBUG] isAdmin: {}", isAdmin);

        if (isAdmin) {
            features = Arrays.stream(Features.values()).collect(Collectors.toSet());
            log.info("[DEBUG] Admin user - all features: {}", features.size());
        } else {
            features = new HashSet<>();
            Long userId = user.getId();
            log.info("[DEBUG] Querying role_feature_permissions by userId: {}", userId);
            List<RoleFeaturePermission> permissions = roleFeaturePermissionRepository.findByUserId(userId);
            log.info("[DEBUG] Found {} permissions for userId: {}", permissions.size(), userId);

            permissions.stream()
                    .filter(p -> Boolean.TRUE.equals(p.getCanRead()) ||
                                 Boolean.TRUE.equals(p.getCanUpdate()))
                    .map(RoleFeaturePermission::getFeature)
                    .filter(Objects::nonNull)
                    .forEach(features::add);

            log.info("[DEBUG] Total features with at least one permission: {}", features.size());
        }

        List<Object> featureDetails = features.stream()
                .map(f -> Map.of("name", f.name(), "displayName", f.getDisplayName(), "path", f.getPath()))
                .collect(Collectors.toList());
        Set<String> featureNames = features.stream().map(Features::name).collect(Collectors.toSet());

        return new LoginResponse(
                accessTokenOf(sessionService.start(AccountType.USER, user.getId(), request.getUsername(),
                        user.getFirstName() + " " + user.getLastName(), user.getRoleType())), "Bearer", request.getUsername(),
                "Login successful for User " + request.getUsername(),
                user.getRoleType(), user.getId(), featureDetails, featureNames, "LOGGED_IN");
    }

    private DistributorLoginResponse authenticateDistributor(Distributor user, LoginRequest request) {
        if (!passwords.matches(request.getPassword(), user.getPassword())) {
            throttle.recordFailure(request.getUsername(), AuditContext.clientIp());
            throw new RuntimeException(BAD_CREDENTIALS);
        }
        if (user.getStatus() != DistributorStatus.ACTIVE) {
            throw new RuntimeException("Username inactive, Contact ADMIN");
        }
        throttle.recordSuccess(request.getUsername(), AuditContext.clientIp());
        passwords.upgrade(AccountTable.DISTRIBUTORS, user.getId(), request.getPassword(), user.getPassword());

        List<Object> featureDetails = List.of(
                Map.of("displayName", "OrderDetails",  "name", "ORDER_DETAILS",  "path", "/order-details"),
                Map.of("displayName", "Dashboard",     "name", "DASHBOARD",      "path", "/dashboard"),
                Map.of("displayName", "Products",      "name", "PRODUCTS",       "path", "/products"),
                Map.of("displayName", "Complaint",     "name", "COMPLAINT",      "path", "/complaint"),
                Map.of("displayName", "PlaceOrder",    "name", "PLACE_ORDER",    "path", "/placeOrder")
        );
        Set<String> featureNames = Set.of("ORDER_DETAILS", "PRODUCTS", "DASHBOARD", "COMPLAINT", "PLACE_ORDER");

        log.info("Distributor logged in: {}", request.getUsername());
        DistributorLoginResponse response = new DistributorLoginResponse(
                null, "Bearer", request.getUsername(),
                "Login successful for Distributor " + request.getUsername(),
                user.getId(), "distributor", featureDetails, featureNames,
                user.getFirstName(), user.getDistributorCode(), "LOGGED_IN");
        response.setChatToken(chatTokens.issueForDistributor(user.getId()));
        return response;
    }

    private static String accessTokenOf(SessionService.IssuedTokens issued) {
        return issued == null ? null : issued.accessToken();
    }

    private List<Object> getSalesPersonFeatures() {
        return List.of(
                Map.of("displayName", "Dashboard",    "name", "DASHBOARD",    "path", "/dashboard"),
                Map.of("displayName", "OrderDetails", "name", "ORDER_DETAILS","path", "/order-details"),
                Map.of("displayName", "Products",     "name", "PRODUCTS",     "path", "/products"),
                Map.of("displayName", "Reporting Manager", "name", "REPORTING_MANAGER", "path", "/sales/salesperson-onboarding"),
                Map.of("displayName", "Sales",        "name", "SALES",        "path", "/sales")
        );
    }

    private Set<String> getSalesPersonFeatureNames() {
        return Set.of("DASHBOARD", "ORDER_DETAILS", "SALES", "REPORTING_MANAGER", "COMPLAINT");
    }

    @Override
    public BaseLoginResponse authenticateWithPermissions(LoginRequest request) {
        log.info("Unified login attempt for {}", request.getUsername());
        throttle.checkAllowed(request.getUsername(), AuditContext.clientIp());

        Optional<Distributor> distOpt = distributorRepository.findByUsername(request.getUsername());
        if (distOpt.isPresent()) {
            return authenticateDistributor(distOpt.get(), request);
        }

        Optional<SalesPerson> salesPersonOpt = salesPersonRepository.findByUsername(request.getUsername());
        if (salesPersonOpt.isPresent()) {
            return authenticateSalesPersonFromTable(salesPersonOpt.get(), request);
        }

        BaseLoginResponse baseResponse = authenticate(request);
        if (!(baseResponse instanceof LoginResponse loginResponse)) {
            throw new RuntimeException("Unified login only supports regular users");
        }

        User user = userRepository.findByUsernameWithRolesAndPermissions(request.getUsername())
                .orElseThrow(() -> new RuntimeException("User not found"));

        List<FeaturePermissionDTO> rolePermissions = getUserPermissions(user);

        log.info("User logged in on web: {}", request.getUsername());
        return new UnifiedLoginResponse(
                loginResponse.getToken(), loginResponse.getType(), loginResponse.getUsername(),
                loginResponse.getMessage(), loginResponse.getRoleType(), loginResponse.getUserId(),
                loginResponse.getFeatures(), loginResponse.getFeatureNames(),
                loginResponse.getLoginStatus(), rolePermissions);
    }

    private List<FeaturePermissionDTO> getUserPermissions(User user) {
        Long userId = user.getId();
        boolean isAdmin = ADMIN_ROLES.contains(user.getRoleType());

        if (isAdmin) {
            return Arrays.stream(Features.values())
                    .map(f -> new FeaturePermissionDTO(userId, RoleFeatureMapping.getFeatureId(f), f.name(),
                            true, true))
                    .collect(Collectors.toList());
        }

        log.info("[DEBUG] getUserPermissions - querying by userId: {}", userId);
        return roleFeaturePermissionRepository.findByUserId(userId)
                .stream()
                .filter(perm -> Boolean.TRUE.equals(perm.getCanRead()) ||
                               Boolean.TRUE.equals(perm.getCanUpdate()))
                .map(perm -> new FeaturePermissionDTO(
                        perm.getUserId(), perm.getFeatureId(), perm.getFeature().name(),
                        perm.getCanRead(), perm.getCanUpdate()))
                .collect(Collectors.toList());
    }

    @Override
    public LoginResponse authenticateSecondUser(LoginRequest request) {
        log.info("Entering authenticateSecondUser() for username: {}", request.getUsername());
        return null;
    }

    @Override
    public UserDetailsDTO getUserDetailsByUsername(String username) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new RuntimeException("User not found with username: " + username));

        UserDetailsDTO dto = new UserDetailsDTO();
        dto.setId(user.getId());
        dto.setUsername(user.getUsername());
        dto.setEmail(user.getEmail());
        dto.setStatus(user.getStatus());
        dto.setFirstName(user.getFirstName());
        dto.setLastName(user.getLastName());
        dto.setCreatedOn(user.getCreatedOn());
        dto.setContactNo(user.getContactNo());
        dto.setAlternateContactNo(user.getAlternateContactNo());
        dto.setBloodGroup(user.getBloodGroup());
        dto.setCompleteAddress(user.getCompleteAddress());
        dto.setDateOfBirth(user.getDateOfBirth());
        dto.setGender(user.getGender());
        dto.setCity(user.getCity());
        dto.setCountry(user.getCountry());
        dto.setZip(user.getZip());
        dto.setLastLoginTime(user.getLastLoginTime());
        dto.setLoggedIn(user.isLoggedIn());
        dto.setPasswordSetDate(user.getPasswordSetDate());
        dto.setRoleType(user.getRoleType());
        return dto;
    }
}

package com.nector.userservice.auth;

import com.nector.userservice.auth.RouteAccessPolicy.Decision;
import com.nector.userservice.model.RoleFeaturePermission;
import com.nector.userservice.repository.RoleFeaturePermissionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RouteAccessPolicyTest {

    private static final String STAFF_ROUTE = "GET /api/permissions/all-users";
    private static final String SALES_ROUTE = "PUT /api/order/approve/{}";
    private static final String SENSITIVE_ROUTE = "DELETE /api/permissions/user_suspend/{}";

    @Mock
    private RoleFeaturePermissionRepository permissions;

    @InjectMocks
    private RouteAccessPolicy policy;

    private static AuthPrincipal staff(boolean admin) {
        return new AuthPrincipal(AccountType.USER, 7L, "staff", "Staff", admin ? "ADMIN" : "HR", admin, 1L);
    }

    private static AuthPrincipal salesperson() {
        return new AuthPrincipal(AccountType.SALESPERSON, 7L, "sales", "Sales", "SALES_OFFICER", false, 2L);
    }

    /** A listed route that matches no controller is a typo, and the real route would silently need staff. */
    @Test
    void everyListedRouteExistsInAController() throws ClassNotFoundException {
        Set<String> existing = controllerRoutes();

        assertThat(existing).containsAll(RouteAccessPolicy.PUBLIC);
        assertThat(existing).containsAll(RouteAccessPolicy.OPEN);
        assertThat(existing).containsAll(RouteAccessPolicy.SALESPERSON);
        assertThat(existing).containsAll(RouteAccessPolicy.SENSITIVE.keySet());
    }

    @Test
    void routeIgnoresVariableNames() {
        assertThat(RouteAccessPolicy.route("PUT", "/api/cart/{cartId}/edit")).isEqualTo("PUT /api/cart/{}/edit");
        assertThat(RouteAccessPolicy.route("HEAD", "/api/order/tracking/")).isEqualTo("GET /api/order/tracking");
    }

    @Test
    void publicAndOpenRoutesNeedNoLogin() {
        RouteAccessPolicy.PUBLIC.forEach(route -> assertThat(policy.check(route, null)).isEqualTo(Decision.ALLOW));
        RouteAccessPolicy.OPEN.forEach(route -> assertThat(policy.check(route, null)).isEqualTo(Decision.ALLOW));
    }

    @Test
    void otherRoutesNeedALogin() {
        assertThat(policy.check(STAFF_ROUTE, null)).isEqualTo(Decision.AUTH_REQUIRED);
        assertThat(policy.check(SALES_ROUTE, null)).isEqualTo(Decision.AUTH_REQUIRED);
        assertThat(policy.check("GET /api/something/new", null)).isEqualTo(Decision.AUTH_REQUIRED);
    }

    @Test
    void salespersonReachesSalesRoutesOnly() {
        assertThat(policy.check(SALES_ROUTE, salesperson())).isEqualTo(Decision.ALLOW);
        assertThat(policy.check(STAFF_ROUTE, salesperson())).isEqualTo(Decision.FORBIDDEN);
        assertThat(policy.check(SENSITIVE_ROUTE, salesperson())).isEqualTo(Decision.FORBIDDEN);
    }

    @Test
    void sensitiveRoutesNeedAdminOrEditPermission() {
        assertThat(policy.check(SENSITIVE_ROUTE, staff(true))).isEqualTo(Decision.ALLOW);
        assertThat(policy.check(SENSITIVE_ROUTE, staff(false))).isEqualTo(Decision.FORBIDDEN);

        RoleFeaturePermission canEdit = new RoleFeaturePermission();
        canEdit.setCanUpdate(true);
        // 12 is USER_RIGHTS and 3 is HR
        when(permissions.findByUserIdAndFeatureId(7L, 12)).thenReturn(List.of());
        when(permissions.findByUserIdAndFeatureId(7L, 3)).thenReturn(List.of(canEdit));

        assertThat(policy.check(SENSITIVE_ROUTE, staff(false))).isEqualTo(Decision.ALLOW);
        assertThat(policy.check("POST /api/admin/roles/create", staff(false))).isEqualTo(Decision.FORBIDDEN);
    }

    @Test
    void approvalRoutesNeedAnEditPermissionOnTheirScreen() {
        List<String> approvals = List.of(
                "POST /api/accounts/payment-approval/{}", "POST /api/accounts/payment-rejection/{}",
                "POST /api/accounts/approve-PI-using-credit/{}", "POST /api/order/{}/approve",
                "POST /api/products/inward-approvals/{}/process",
                "POST /api/products/scrap-outward-approvals/{}/process",
                "POST /api/distributors/order-confirmation/{}/approve", "PUT /api/order/approve/{}",
                "DELETE /api/cart/{}/dismiss");
        approvals.forEach(route -> {
            assertThat(RouteAccessPolicy.SENSITIVE).containsKey(route);
            assertThat(policy.check(route, staff(true))).as(route).isEqualTo(Decision.ALLOW);
            assertThat(policy.check(route, staff(false))).as(route).isEqualTo(Decision.FORBIDDEN);
        });
    }

    @Test
    void staffWithEditPermissionOnThePaymentScreenMayApprovePayments() {
        RoleFeaturePermission canEdit = new RoleFeaturePermission();
        canEdit.setCanUpdate(true);
        RoleFeaturePermission readOnly = new RoleFeaturePermission();
        readOnly.setCanRead(true);
        readOnly.setCanUpdate(false);
        // 29 and 36 are not looked up by id here: any permission row with canUpdate on a listed feature is enough
        when(permissions.findByUserIdAndFeatureId(org.mockito.ArgumentMatchers.eq(7L), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(List.of(readOnly));
        assertThat(policy.check("POST /api/accounts/payment-approval/{}", staff(false))).isEqualTo(Decision.FORBIDDEN);

        when(permissions.findByUserIdAndFeatureId(7L, com.nector.userservice.common.RoleFeatureMapping
                .getFeatureId(com.nector.userservice.common.features.Features.ACCOUNTS_PAYMENT_REQUESTS)))
                .thenReturn(List.of(canEdit));
        assertThat(policy.check("POST /api/accounts/payment-approval/{}", staff(false))).isEqualTo(Decision.ALLOW);
    }

    @Test
    void salespeopleKeepTheirOrderRoutesAndStaffRulesDoNotApplyToThem() {
        assertThat(policy.check("PUT /api/order/approve/{}", salesperson())).isEqualTo(Decision.ALLOW);
        assertThat(policy.check("DELETE /api/cart/{}/dismiss", salesperson())).isEqualTo(Decision.ALLOW);
        assertThat(policy.check("POST /api/accounts/payment-approval/{}", salesperson())).isEqualTo(Decision.FORBIDDEN);
    }

    private static Set<String> controllerRoutes() throws ClassNotFoundException {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Controller.class));
        Set<String> routes = new HashSet<>();
        for (var definition : scanner.findCandidateComponents("com.nector.userservice")) {
            Class<?> controller = Class.forName(definition.getBeanClassName());
            var base = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
            String[] prefixes = base == null || base.path().length == 0 ? new String[]{""} : base.path();
            for (Method method : controller.getDeclaredMethods()) {
                var mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (mapping == null) {
                    continue;
                }
                String[] paths = mapping.path().length == 0 ? new String[]{""} : mapping.path();
                for (String prefix : prefixes) {
                    for (String path : paths) {
                        String full = ("/" + prefix + "/" + path).replaceAll("/+", "/");
                        for (RequestMethod verb : mapping.method()) {
                            routes.add(RouteAccessPolicy.route(verb.name(), full));
                        }
                    }
                }
            }
        }
        return routes;
    }
}

package com.nector.userservice.auth;

import com.nector.userservice.common.RoleFeatureMapping;
import com.nector.userservice.common.features.Features;
import com.nector.userservice.repository.RoleFeaturePermissionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Who may call which route. A route is "METHOD /path", with every path variable written as {}.
 * A route that is not listed here needs a staff session.
 */
@Component
@RequiredArgsConstructor
public class RouteAccessPolicy {

    public enum AccessClass { PUBLIC, OPEN, SALESPERSON, STAFF }

    public enum Decision { ALLOW, AUTH_REQUIRED, FORBIDDEN }

    static final Set<String> PUBLIC = Set.of(
            "POST /api/auth/login",
            "POST /api/auth/login/secondUser",
            "POST /api/auth/logout",
            // renewal runs on the refresh token alone, because the access token it replaces has expired
            "POST /api/auth/refresh",
            "POST /api/auth/forgot-password/{}",
            // signup page
            "POST /api/createUsers",
            "GET /api/admin/roles/by-category");

    /** Routes the distributor screens use. Distributors have no session, so these cannot require one. */
    static final Set<String> OPEN = Set.of(
            "GET /api/accounts/collection-analytics",
            "GET /api/accounts/ledger-updated-payments",
            "GET /api/accounts/payment-history/{}",
            "POST /api/accounts/update-balance",
            "GET /api/cart/getActiveCart",
            "POST /api/cart/items",
            "DELETE /api/cart/items/{}",
            "PUT /api/cart/{}/edit",
            "POST /api/cart/placeOrder",
            "POST /api/complaints/create",
            "GET /api/complaints/filter",
            "GET /api/content/notifications/all",
            "GET /api/content/offers/all",
            "GET /api/dashboard/analytics",
            "GET /api/dashboard/monthly-sales",
            "GET /api/dashboard/distributor-orders",
            "GET /api/dashboard/volume-analytics",
            "GET /api/dashboard/volume-summary",
            "POST /api/dealers",
            "GET /api/dealers/distributor/{}",
            "POST /api/dealer-ledger",
            "GET /api/dealer-ledger/by-distributor",
            "GET /api/dealer-ledger/summary/by-distributor",
            "POST /api/dealer-ledger/download-pdf",
            "POST /api/dealer-sales",
            "DELETE /api/dealer-sales/{}",
            "GET /api/dealer-sales/dealer/{}",
            "POST /api/dealer-sales/orders",
            "GET /api/dealer-sales/orders/dealer/{}",
            "GET /api/dealer-sales/orders/distributor/{}",
            "GET /api/dealer-sales/orders/{}/invoice/download",
            "GET /api/distributors/{}",
            "GET /api/distributors/{}/orders",
            "GET /api/distributors/{}/stock",
            "GET /api/distributors/{}/dispatch-report",
            "POST /api/distributors/{}/confirm-order",
            "GET /api/dispatch/gdn/{}/download",
            "GET /api/invoices/order/{}/download",
            "GET /api/order/proforma-invoice/{}/download",
            "GET /api/order/tracking",
            "GET /api/products/finished-products");

    /** Routes the salesperson screens use beyond the open ones. Staff may call them too. */
    static final Set<String> SALESPERSON = Set.of(
            "GET /api/auth/me",
            "GET /api/auth/sessions",
            "DELETE /api/auth/sessions/{}",
            "POST /api/auth/logout-all",
            "PUT /api/order/approve/{}",
            "POST /api/accounts/approve-PI/{}",
            "DELETE /api/cart/{}/dismiss",
            "POST /api/distributors/create-distributor",
            "POST /api/sales-hierarchy/create",
            "PUT /api/sales-hierarchy/update/{}",
            "DELETE /api/sales-hierarchy/delete/{}",
            "GET /api/accounts/pending-payments",
            "GET /api/dashboard/orders",
            "GET /api/dashboard/sales-hierarchy-analytics",
            "GET /api/dealers/analytics/salesperson/{}",
            "GET /api/dealers/by-salesperson/{}",
            "GET /api/dispatch/gdn/all",
            "GET /api/distributors/{}/balance",
            "GET /api/employee/kra-kpi/results-with-grades/{}",
            "GET /api/order/approve-carts",
            "GET /api/order/hierarchy-orders",
            "GET /api/order/placed-carts",
            "GET /api/order/proforma-invoice/all",
            "GET /api/sales-hierarchy/by-role",
            "GET /api/sales-hierarchy/list",
            "GET /api/sales-hierarchy/roles/dropdown",
            "GET /api/sales-mapping/salesperson/{}");

    private static final List<Features> USER_ADMIN = List.of(Features.USER_RIGHTS, Features.HR);
    private static final List<Features> RIGHTS_ADMIN = List.of(Features.USER_RIGHTS);
    private static final List<Features> ONBOARDING = List.of(Features.HR, Features.ADMIN_APPROVAL);
    // Approvals move money and stock, so a staff account needs edit permission on the screen that does them.
    private static final List<Features> PAYMENT_APPROVAL = List.of(Features.ACCOUNTS_PAYMENT_REQUESTS,
            Features.ACCOUNTS_MASTER, Features.ACCOUNTS);
    private static final List<Features> PI_APPROVAL = List.of(Features.ACCOUNTS_PI_UPDATE,
            Features.ACCOUNTS_PAYMENT_REQUESTS, Features.ACCOUNTS_MASTER, Features.ACCOUNTS, Features.DISPATCH);
    private static final List<Features> ORDER_APPROVAL = List.of(Features.SALES, Features.ORDER_DETAILS,
            Features.DISPATCH);
    private static final List<Features> INWARD_APPROVAL = List.of(Features.ADMIN_APPROVAL, Features.INVENTORY_MASTERS,
            Features.INVENTORY_INWARD, Features.INVENTORY);
    private static final List<Features> SCRAP_APPROVAL = List.of(Features.ADMIN_APPROVAL, Features.INVENTORY_OUTWARD,
            Features.INVENTORY);
    private static final List<Features> ADMIN_APPROVAL = List.of(Features.ADMIN_APPROVAL);

    /**
     * Staff routes that also need admin rights, or edit permission on one of the listed features. A salesperson uses
     * the routes of the SALESPERSON class instead; AccountGuard checks that the record is theirs.
     */
    static final Map<String, List<Features>> SENSITIVE = sensitive();

    private static Map<String, List<Features>> sensitive() {
        Map<String, List<Features>> rules = new LinkedHashMap<>();
        // The HR screen edits, suspends and deletes users and assigns their roles.
        rules.put("PATCH /api/permissions/user_edit/{}", USER_ADMIN);
        rules.put("DELETE /api/permissions/user_suspend/{}", USER_ADMIN);
        rules.put("DELETE /api/permissions/user_delete/{}", USER_ADMIN);
        rules.put("POST /api/admin/roles/assign-user", USER_ADMIN);
        rules.put("DELETE /api/admin/roles/remove-user", USER_ADMIN);
        rules.put("POST /api/admin/roles/create", RIGHTS_ADMIN);
        rules.put("PUT /api/role-feature-permissions/user/{}/feature/{}", RIGHTS_ADMIN);
        rules.put("PUT /api/role-feature-permissions/user/{}/bulk", RIGHTS_ADMIN);
        rules.put("DELETE /api/role-feature-permissions/user/{}/feature/{}", RIGHTS_ADMIN);
        rules.put("PUT /api/role-feature-permissions/role/{}/feature/{}", RIGHTS_ADMIN);
        rules.put("PUT /api/role-feature-permissions/role/{}/bulk", RIGHTS_ADMIN);
        rules.put("POST /api/hrmaster/process-approval", ONBOARDING);
        rules.put("PATCH /api/hrmaster/edit-pending/{}", ONBOARDING);
        rules.put("POST /api/accounts/payment-approval/{}", PAYMENT_APPROVAL);
        rules.put("POST /api/accounts/payment-rejection/{}", PAYMENT_APPROVAL);
        rules.put("POST /api/accounts/approve-PI/{}", PI_APPROVAL);
        rules.put("POST /api/accounts/approve-PI-using-credit/{}", PI_APPROVAL);
        rules.put("POST /api/accounts/approve-payment/{}", PI_APPROVAL);
        rules.put("POST /api/order/{}/approve", PI_APPROVAL);
        rules.put("PUT /api/order/approve/{}", ORDER_APPROVAL);
        rules.put("DELETE /api/cart/{}/dismiss", ORDER_APPROVAL);
        rules.put("POST /api/products/inward-approvals/{}/process", INWARD_APPROVAL);
        rules.put("POST /api/products/scrap-outward-approvals/{}/process", SCRAP_APPROVAL);
        rules.put("POST /api/distributors/order-confirmation/{}/approve", ADMIN_APPROVAL);
        return rules;
    }

    private final RoleFeaturePermissionRepository permissions;

    /** "GET", "/api/cart/{cartId}/edit" becomes "GET /api/cart/{}/edit". HEAD is treated as GET. */
    public static String route(String method, String pattern) {
        String path = pattern.replaceAll("\\{[^/]*}", "{}");
        if (path.length() > 1 && path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        return ("HEAD".equals(method) ? "GET" : method) + " " + path;
    }

    public AccessClass classify(String route) {
        if (PUBLIC.contains(route)) {
            return AccessClass.PUBLIC;
        }
        // Chat identifies the caller itself and refuses anyone it cannot (distributors have no session).
        if (OPEN.contains(route) || route.contains(" /api/chat/")) {
            return AccessClass.OPEN;
        }
        if (SALESPERSON.contains(route)) {
            return AccessClass.SALESPERSON;
        }
        return AccessClass.STAFF;
    }

    /** @param actor the signed-in account, or null */
    public Decision check(String route, AuthPrincipal actor) {
        AccessClass accessClass = classify(route);
        if (accessClass == AccessClass.PUBLIC || accessClass == AccessClass.OPEN) {
            return Decision.ALLOW;
        }
        if (actor == null) {
            return Decision.AUTH_REQUIRED;
        }
        if (!actor.isStaff()) {
            return accessClass == AccessClass.SALESPERSON ? Decision.ALLOW : Decision.FORBIDDEN;
        }
        List<Features> needed = SENSITIVE.get(route);
        if (needed == null || actor.admin()) {
            return Decision.ALLOW;
        }
        boolean granted = needed.stream().anyMatch(feature -> canEdit(actor.accountId(), feature));
        return granted ? Decision.ALLOW : Decision.FORBIDDEN;
    }

    private boolean canEdit(Long userId, Features feature) {
        return permissions.findByUserIdAndFeatureId(userId, RoleFeatureMapping.getFeatureId(feature)).stream()
                .anyMatch(permission -> Boolean.TRUE.equals(permission.getCanUpdate()));
    }
}

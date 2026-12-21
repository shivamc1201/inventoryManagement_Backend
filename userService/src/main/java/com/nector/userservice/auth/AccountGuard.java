package com.nector.userservice.auth;

import com.nector.userservice.common.UserStatus;
import com.nector.userservice.enums.SalesRole;
import com.nector.userservice.interceptors.distributor.repository.DistributorRepository;
import com.nector.userservice.interceptors.salesMapping.model.MappingStatus;
import com.nector.userservice.interceptors.salesMapping.repository.SalesMappingRepository;
import com.nector.userservice.model.Cart;
import com.nector.userservice.model.SalesPerson;
import com.nector.userservice.model.User;
import com.nector.userservice.repository.CartRepository;
import com.nector.userservice.repository.SalesPersonRepository;
import com.nector.userservice.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Account rules that depend on the request's content, which the route rules cannot see.
 * Calls without a session are left to the route rules.
 */
@Component
@RequiredArgsConstructor
public class AccountGuard {

    private final UserRepository users;
    private final AccessEnforcement enforcement;
    private final SalesPersonRepository salesPersons;
    private final SalesMappingRepository salesMappings;
    private final CartRepository carts;
    private final DistributorRepository distributors;

    /** Only a SUPER_ADMIN may change a SUPER_ADMIN account, or make an account one. */
    public void checkStaffAccountChange(Long targetUserId, String newRoleType) {
        AuthPrincipal actor = CurrentActor.get().orElse(null);
        if (actor == null || actor.isSuperAdmin()) {
            return;
        }
        boolean targetIsSuperAdmin = users.findById(targetUserId)
                .map(User::getRoleType).filter("SUPER_ADMIN"::equals).isPresent();
        if (targetIsSuperAdmin || "SUPER_ADMIN".equals(newRoleType)) {
            enforcement.refuse(403, "FORBIDDEN", "Only a super admin can change a super admin account.");
        }
    }

    /** A salesperson may set their own password but not another salesperson's. */
    public void checkSalesPasswordChange(Long targetSalesPersonId, String newPassword) {
        AuthPrincipal actor = CurrentActor.get().orElse(null);
        if (actor == null || actor.isStaff() || newPassword == null || newPassword.isBlank()
                || actor.accountId().equals(targetSalesPersonId)) {
            return;
        }
        enforcement.refuse(403, "FORBIDDEN", "You cannot change another salesperson's password.");
    }

    /**
     * A salesperson may edit only people below them in the hierarchy, and may edit themselves only without changing
     * their own role, status or manager. Staff accounts and calls without a session are left to the route rules.
     */
    public void checkSalesPersonEdit(Long targetId, SalesRole newRole, UserStatus newStatus, Long newManagerId) {
        AuthPrincipal actor = salespersonActor();
        if (actor == null) {
            return;
        }
        if (actor.accountId().equals(targetId)) {
            SalesPerson self = salesPersons.findById(targetId).orElse(null);
            boolean changesOwnPosition = self != null
                    && ((newRole != null && newRole != self.getRole())
                    || (newStatus != null && newStatus != self.getStatus())
                    || (newManagerId != null && !newManagerId.equals(self.getManagerId())));
            if (changesOwnPosition) {
                enforcement.refuse(403, "FORBIDDEN", "You cannot change your own role, status or manager.");
            }
            return;
        }
        requireBelow(actor, targetId, "You can only edit salespeople who report to you.");
    }

    /** A salesperson may deactivate only people below them in the hierarchy. */
    public void checkSalesPersonDelete(Long targetId) {
        AuthPrincipal actor = salespersonActor();
        if (actor != null) {
            requireBelow(actor, targetId, "You can only remove salespeople who report to you.");
        }
    }

    /**
     * A salesperson may approve or dismiss an order only for a distributor that is theirs or belongs to someone below
     * them: the order's own salesperson, the distributor's salesperson, or an active mapping.
     */
    public void checkSalesOrderAction(Long cartId) {
        AuthPrincipal actor = salespersonActor();
        if (actor == null) {
            return;
        }
        Cart cart = carts.findById(cartId).orElse(null);
        if (cart == null) {
            return; // the service reports a missing order in its usual way
        }
        Set<Long> mine = selfAndBelow(actor.accountId());
        if (cart.getSalespersonId() != null && mine.contains(cart.getSalespersonId())) {
            return;
        }
        Long distributorId = cart.getDistributorId();
        if (distributorId != null) {
            boolean ownDistributor = distributors.findById(distributorId)
                    .map(d -> d.getSalespersonId() != null && mine.contains(d.getSalespersonId())).orElse(false);
            boolean mapped = salesMappings.findByDistributorId(distributorId).stream()
                    .anyMatch(m -> m.getStatus() == MappingStatus.ACTIVE && mine.contains(m.getSalespersonId()));
            if (ownDistributor || mapped) {
                return;
            }
        }
        enforcement.refuse(403, "FORBIDDEN", "This order does not belong to you or your team.");
    }

    private AuthPrincipal salespersonActor() {
        AuthPrincipal actor = CurrentActor.get().orElse(null);
        return actor == null || actor.isStaff() ? null : actor;
    }

    private void requireBelow(AuthPrincipal actor, Long targetId, String message) {
        if (actor.accountId().equals(targetId) || !selfAndBelow(actor.accountId()).contains(targetId)) {
            enforcement.refuse(403, "FORBIDDEN", message);
        }
    }

    /** The salesperson and everyone who reports to them, directly or through other managers. */
    Set<Long> selfAndBelow(Long salespersonId) {
        Set<Long> seen = new HashSet<>();
        Deque<Long> queue = new ArrayDeque<>();
        queue.add(salespersonId);
        while (!queue.isEmpty()) {
            Long id = queue.poll();
            if (seen.add(id)) {
                salesPersons.findByManagerId(id).stream().map(SalesPerson::getId).filter(Objects::nonNull)
                        .forEach(queue::add);
            }
        }
        return seen;
    }
}

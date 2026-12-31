package com.nector.userservice.auth;

import com.nector.userservice.common.UserStatus;
import com.nector.userservice.enums.SalesRole;
import com.nector.userservice.interceptors.distributor.model.Distributor;
import com.nector.userservice.interceptors.distributor.repository.DistributorRepository;
import com.nector.userservice.interceptors.salesMapping.model.MappingStatus;
import com.nector.userservice.interceptors.salesMapping.model.SalespersonDistributorMapping;
import com.nector.userservice.interceptors.salesMapping.repository.SalesMappingRepository;
import com.nector.userservice.model.Cart;
import com.nector.userservice.model.SalesPerson;
import com.nector.userservice.repository.CartRepository;
import com.nector.userservice.repository.SalesPersonRepository;
import com.nector.userservice.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;

/** A salesperson may act only on their own team: edits, removals and order approvals. */
@ExtendWith(MockitoExtension.class)
class AccountGuardTest {

    // Hierarchy: 1 manages 2 and 3; 2 manages 4. Salesperson 9 is on another team.
    private static final long BOSS = 1, MID = 2, OTHER_REPORT = 3, JUNIOR = 4, OUTSIDER = 9;

    @Mock
    private UserRepository users;
    @Mock
    private SalesPersonRepository salesPersons;
    @Mock
    private SalesMappingRepository mappings;
    @Mock
    private CartRepository carts;
    @Mock
    private DistributorRepository distributors;

    private AccountGuard guard;

    @BeforeEach
    void setUp() {
        guard = new AccountGuard(users, new AccessEnforcement(true), salesPersons, mappings, carts, distributors);
        lenient().when(salesPersons.findByManagerId(BOSS)).thenReturn(List.of(person(MID, SalesRole.AREA_SALES_MGR, BOSS),
                person(OTHER_REPORT, SalesRole.SALES_OFFICER, BOSS)));
        lenient().when(salesPersons.findByManagerId(MID)).thenReturn(List.of(person(JUNIOR, SalesRole.SALES_EXECUTIVE, MID)));
        lenient().when(salesPersons.findByManagerId(JUNIOR)).thenReturn(List.of());
        lenient().when(salesPersons.findByManagerId(OTHER_REPORT)).thenReturn(List.of());
        lenient().when(salesPersons.findByManagerId(OUTSIDER)).thenReturn(List.of());
        lenient().when(salesPersons.findById(MID)).thenReturn(Optional.of(person(MID, SalesRole.AREA_SALES_MGR, BOSS)));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static SalesPerson person(long id, SalesRole role, Long manager) {
        SalesPerson p = new SalesPerson();
        p.setId(id);
        p.setRole(role);
        p.setManagerId(manager);
        p.setStatus(UserStatus.ACTIVE);
        return p;
    }

    private static void signInAs(AccountType type, long id) {
        AuthPrincipal principal = new AuthPrincipal(type, id, "u" + id, "U", type == AccountType.USER ? "ADMIN" : "SALES_OFFICER",
                false, 1L);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }

    @Test
    void salespersonMayEditAndRemoveSomeoneBelowThemAtAnyDepth() {
        signInAs(AccountType.SALESPERSON, BOSS);
        guard.checkSalesPersonEdit(MID, null, null, null);
        guard.checkSalesPersonEdit(JUNIOR, SalesRole.SALES_OFFICER, null, null);
        guard.checkSalesPersonDelete(JUNIOR);
    }

    @Test
    void salespersonMayNotEditOrRemoveSomeoneOutsideTheirTeamOrAbove() {
        signInAs(AccountType.SALESPERSON, MID);
        assertThatThrownBy(() -> guard.checkSalesPersonEdit(OUTSIDER, null, null, null)).isInstanceOf(AccessRefusedException.class);
        assertThatThrownBy(() -> guard.checkSalesPersonEdit(BOSS, null, null, null)).isInstanceOf(AccessRefusedException.class);
        assertThatThrownBy(() -> guard.checkSalesPersonEdit(OTHER_REPORT, null, null, null)).isInstanceOf(AccessRefusedException.class);
        assertThatThrownBy(() -> guard.checkSalesPersonDelete(OUTSIDER)).isInstanceOf(AccessRefusedException.class);
        assertThatThrownBy(() -> guard.checkSalesPersonDelete(MID)).as("not oneself").isInstanceOf(AccessRefusedException.class);
    }

    @Test
    void salespersonMayEditThemselvesButNotPromoteThemselves() {
        signInAs(AccountType.SALESPERSON, MID);
        guard.checkSalesPersonEdit(MID, SalesRole.AREA_SALES_MGR, UserStatus.ACTIVE, BOSS);
        guard.checkSalesPersonEdit(MID, null, null, null);
        assertThatThrownBy(() -> guard.checkSalesPersonEdit(MID, SalesRole.NATIONAL_SALES_MGR, null, null))
                .isInstanceOf(AccessRefusedException.class);
        assertThatThrownBy(() -> guard.checkSalesPersonEdit(MID, null, null, 77L)).isInstanceOf(AccessRefusedException.class);
    }

    @Test
    void staffAndSessionlessCallsAreLeftToTheRouteRules() {
        guard.checkSalesPersonEdit(OUTSIDER, null, null, null);
        guard.checkSalesPersonDelete(OUTSIDER);
        guard.checkSalesOrderAction(5L);
        signInAs(AccountType.USER, 5);
        guard.checkSalesPersonEdit(OUTSIDER, null, null, null);
        guard.checkSalesOrderAction(5L);
    }

    private Cart cart(Long salesperson, Long distributor) {
        Cart cart = new Cart();
        cart.setSalespersonId(salesperson);
        cart.setDistributorId(distributor);
        return cart;
    }

    @Test
    void orderBelongsToTheTeamWhenTheOrderTheDistributorOrAMappingPointsAtIt() {
        signInAs(AccountType.SALESPERSON, MID);
        // the order's own salesperson is on the team (JUNIOR reports to MID)
        lenient().when(carts.findById(10L)).thenReturn(Optional.of(cart(JUNIOR, 100L)));
        guard.checkSalesOrderAction(10L);

        // the distributor's salesperson is the actor
        Distributor owned = new Distributor();
        owned.setSalespersonId(MID);
        lenient().when(carts.findById(11L)).thenReturn(Optional.of(cart(null, 101L)));
        lenient().when(distributors.findById(101L)).thenReturn(Optional.of(owned));
        guard.checkSalesOrderAction(11L);

        // an active mapping to the actor
        SalespersonDistributorMapping active = new SalespersonDistributorMapping();
        active.setSalespersonId(MID);
        active.setStatus(MappingStatus.ACTIVE);
        lenient().when(carts.findById(12L)).thenReturn(Optional.of(cart(null, 102L)));
        lenient().when(distributors.findById(102L)).thenReturn(Optional.empty());
        lenient().when(mappings.findByDistributorId(102L)).thenReturn(List.of(active));
        guard.checkSalesOrderAction(12L);
    }

    @Test
    void orderOfAnotherTeamOrAnInactiveMappingIsRefused() {
        signInAs(AccountType.SALESPERSON, MID);
        Distributor foreign = new Distributor();
        foreign.setSalespersonId(OUTSIDER);
        lenient().when(carts.findById(20L)).thenReturn(Optional.of(cart(OUTSIDER, 200L)));
        lenient().when(distributors.findById(200L)).thenReturn(Optional.of(foreign));
        lenient().when(mappings.findByDistributorId(200L)).thenReturn(List.of());
        assertThatThrownBy(() -> guard.checkSalesOrderAction(20L)).isInstanceOf(AccessRefusedException.class);

        SalespersonDistributorMapping inactive = new SalespersonDistributorMapping();
        inactive.setSalespersonId(MID);
        inactive.setStatus(MappingStatus.INACTIVE);
        lenient().when(carts.findById(21L)).thenReturn(Optional.of(cart(null, 201L)));
        lenient().when(distributors.findById(201L)).thenReturn(Optional.empty());
        lenient().when(mappings.findByDistributorId(201L)).thenReturn(List.of(inactive));
        assertThatThrownBy(() -> guard.checkSalesOrderAction(21L)).isInstanceOf(AccessRefusedException.class);

        // a missing order is left for the service to report
        lenient().when(carts.findById(22L)).thenReturn(Optional.empty());
        guard.checkSalesOrderAction(22L);
        assertThat(guard.selfAndBelow(BOSS)).containsExactlyInAnyOrder(BOSS, MID, OTHER_REPORT, JUNIOR);
    }
}

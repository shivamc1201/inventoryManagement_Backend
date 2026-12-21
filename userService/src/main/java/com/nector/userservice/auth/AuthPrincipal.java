package com.nector.userservice.auth;

/** Who the server has established is making the current request. */
public record AuthPrincipal(
        AccountType accountType,
        Long accountId,
        String username,
        String name,
        String role,
        boolean admin,
        Long sessionId) {

    public boolean isStaff() {
        return accountType == AccountType.USER;
    }

    public boolean isSuperAdmin() {
        return isStaff() && "SUPER_ADMIN".equals(role);
    }
}

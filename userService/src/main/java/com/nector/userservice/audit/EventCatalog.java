package com.nector.userservice.audit;

import java.util.Locale;
import java.util.Map;

/** The one place that says which module, action and severity an event type has. */
final class EventCatalog {

    record Meta(String module, String action, String severity, boolean privileged) {
    }

    private static final Map<String, Meta> EXPLICIT = Map.ofEntries(
            Map.entry("AUTH.LOGIN", new Meta("AUTH", "LOGIN", "INFO", false)),
            Map.entry("AUTH.LOGIN_FAILED", new Meta("AUTH", "LOGIN", "SENSITIVE", false)),
            Map.entry("AUTH.LOGOUT", new Meta("AUTH", "LOGOUT", "INFO", false)),
            Map.entry("AUTH.SESSION_EXPIRED", new Meta("AUTH", "SESSION_EXPIRED", "INFO", false)),
            Map.entry("AUTH.REFRESH_REUSE", new Meta("AUTH", "REFRESH_REUSE", "CRITICAL", false)),
            Map.entry("AUTH.SESSION_REVOKED", new Meta("AUTH", "SESSION_REVOKED", "SENSITIVE", true)),
            Map.entry("USERS.USER.UPDATE", new Meta("USERS", "UPDATE", "SENSITIVE", true)),
            Map.entry("USERS.USER.SUSPEND", new Meta("USERS", "SUSPEND", "CRITICAL", true)),
            Map.entry("USERS.USER.DELETE", new Meta("USERS", "DELETE", "CRITICAL", true)),
            Map.entry("USERS.ROLE.CREATE", new Meta("USERS", "CREATE", "SENSITIVE", true)),
            Map.entry("USERS.ROLE.ASSIGN", new Meta("USERS", "ASSIGN", "CRITICAL", true)),
            Map.entry("USERS.ROLE.REMOVE", new Meta("USERS", "REMOVE", "CRITICAL", true)),
            Map.entry("HR.ONBOARDING.APPROVE", new Meta("HR", "APPROVE", "CRITICAL", true)),
            Map.entry("HR.ONBOARDING.REJECT", new Meta("HR", "REJECT", "SENSITIVE", true)),
            Map.entry("HR.SALESPERSON.UPDATE", new Meta("HR", "UPDATE", "SENSITIVE", true)),
            Map.entry("HR.SALESPERSON.DELETE", new Meta("HR", "DELETE", "CRITICAL", true)),
            Map.entry("ACCOUNTS.PAYMENT.APPROVE", new Meta("ACCOUNTS", "APPROVE", "CRITICAL", false)),
            Map.entry("ACCOUNTS.PAYMENT.REJECT", new Meta("ACCOUNTS", "REJECT", "SENSITIVE", false)),
            Map.entry("ACCOUNTS.PI.APPROVE", new Meta("ACCOUNTS", "APPROVE", "CRITICAL", false)),
            Map.entry("ORDERS.ORDER.APPROVE", new Meta("ORDERS", "APPROVE", "SENSITIVE", false)),
            Map.entry("ORDERS.ORDER.DISMISS", new Meta("ORDERS", "REJECT", "SENSITIVE", false)),
            Map.entry("INVENTORY.INWARD.APPROVE", new Meta("INVENTORY", "APPROVE", "SENSITIVE", false)),
            Map.entry("INVENTORY.INWARD.REJECT", new Meta("INVENTORY", "REJECT", "INFO", false)),
            Map.entry("INVENTORY.SCRAP_OUTWARD.APPROVE", new Meta("INVENTORY", "APPROVE", "SENSITIVE", false)),
            Map.entry("INVENTORY.SCRAP_OUTWARD.REJECT", new Meta("INVENTORY", "REJECT", "INFO", false)),
            Map.entry("AUDIT.RECORD.VIEW", new Meta("AUDIT", "VIEW", "INFO", false)),
            Map.entry("AUDIT.EXPORT", new Meta("AUDIT", "EXPORT", "SENSITIVE", true)),
            Map.entry("REPORTS.EXPORT", new Meta("REPORTS", "EXPORT", "INFO", false)),
            Map.entry("SYSTEM.REQUEST.REFUSED", new Meta("SYSTEM", "DENIED", "SENSITIVE", false)),
            Map.entry("SYSTEM.REQUEST.FAILED", new Meta("SYSTEM", "FAILED", "INFO", false)));

    private EventCatalog() {
    }

    static Meta of(AuditEvent event) {
        Meta meta = EXPLICIT.get(event.eventType);
        if (meta == null) {
            String[] parts = event.eventType.split("\\.");
            meta = new Meta(parts[0], parts[parts.length - 1], "INFO", false);
        }
        if (event.severity != null) {
            meta = new Meta(meta.module(), meta.action(), event.severity, Boolean.TRUE.equals(event.privileged));
        }
        return meta;
    }

    /** Module for a change that no business code described, from the entity's name. */
    static String moduleOf(String entity) {
        String name = entity.toLowerCase(Locale.ROOT);
        if (hasAny(name, "role", "permission", "approval") && hasAny(name, "role", "permission", "user")) {
            return "USERS";
        }
        if (name.equals("user") || name.startsWith("user")) {
            return "USERS";
        }
        if (hasAny(name, "salesperson", "onboarding", "kpi", "kra", "employee", "hierarchy", "designation")) {
            return "HR";
        }
        if (hasAny(name, "payment", "ledger", "voucher", "cashbook", "proforma", "credit", "invoice", "transaction")) {
            return "ACCOUNTS";
        }
        if (hasAny(name, "cart", "order", "dispatch", "gdn", "tracking")) {
            return "ORDERS";
        }
        if (hasAny(name, "distributor", "dealer")) {
            return "DISTRIBUTORS";
        }
        if (hasAny(name, "product", "stock", "inventory", "machinepart", "scrap", "rawmaterial", "unit", "promotional")) {
            return "INVENTORY";
        }
        if (hasAny(name, "bom", "production", "recipe")) {
            return "BOM";
        }
        if (hasAny(name, "offer", "notification", "complaint", "content", "price")) {
            return "CONTENT";
        }
        return "GENERAL";
    }

    /** Changes to these records are sensitive whatever route made them. */
    static boolean sensitiveEntity(String entity) {
        String name = entity.toLowerCase(Locale.ROOT);
        return hasAny(name, "user", "role", "permission", "salesperson", "payment", "ledger", "voucher", "credit",
                "distributor");
    }

    static boolean privilegedEntity(String entity) {
        String name = entity.toLowerCase(Locale.ROOT);
        return hasAny(name, "role", "permission") || name.equals("user");
    }

    static String upperSnake(String camel) {
        return camel.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toUpperCase(Locale.ROOT);
    }

    private static boolean hasAny(String name, String... parts) {
        for (String part : parts) {
            if (name.contains(part)) {
                return true;
            }
        }
        return false;
    }
}

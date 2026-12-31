package com.nector.userservice.audit;

import com.nector.userservice.exception.BusinessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

/** The filters of the audit list, summary and export. Built from query parameters. */
public record AuditFilter(Instant from, Instant to, String user, String actorType, Long actorId, String module,
                          String action, String eventType, String status, String severity, String ip,
                          String entityType, String entityId, boolean criticalOnly, boolean privilegedOnly,
                          String requestId, String q, boolean withChanges) {

    public static AuditFilter of(String from, String to, String user, String actorType, Long actorId, String module,
                                 String action, String eventType, String status, String severity, String ip,
                                 String entityType, String entityId, Boolean critical, Boolean privileged,
                                 String requestId, String q) {
        return new AuditFilter(instant(from, false), instant(to, true), blank(user), blank(actorType), actorId,
                blank(module), blank(action), blank(eventType), blank(status), blank(severity), blank(ip),
                blank(entityType), blank(entityId), Boolean.TRUE.equals(critical), Boolean.TRUE.equals(privileged),
                blank(requestId), blank(q), false);
    }

    /** Only events that recorded before/after values. */
    public AuditFilter onlyWithChanges(boolean value) {
        return new AuditFilter(from, to, user, actorType, actorId, module, action, eventType, status, severity, ip,
                entityType, entityId, criticalOnly, privilegedOnly, requestId, q, value);
    }

    /** Accepts an ISO instant (2026-12-01T00:00:00Z) or a plain date (2026-12-01, taken as a UTC day). */
    static Instant instant(String value, boolean endOfDay) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            if (value.length() <= 10) {
                LocalDate date = LocalDate.parse(value);
                return endOfDay ? date.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC)
                        : date.atStartOfDay().toInstant(ZoneOffset.UTC);
            }
            return Instant.parse(value);
        } catch (RuntimeException e) {
            throw new BusinessException("Invalid date: " + value);
        }
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /** The WHERE clause (starting with " WHERE 1=1") and its parameters. */
    String where(MapSqlParameterSource params) {
        StringBuilder sql = new StringBuilder(" WHERE 1=1");
        if (from != null) {
            sql.append(" AND e.occurred_at >= :from");
            params.addValue("from", java.sql.Timestamp.from(from));
        }
        if (to != null) {
            sql.append(" AND e.occurred_at < :to");
            params.addValue("to", java.sql.Timestamp.from(to));
        }
        if (user != null) {
            sql.append(" AND (e.actor_username ILIKE :user OR e.actor_name ILIKE :user)");
            params.addValue("user", "%" + like(user) + "%");
        }
        if (actorType != null) {
            sql.append(" AND e.actor_type = :actorType");
            params.addValue("actorType", actorType);
        }
        if (actorId != null) {
            sql.append(" AND e.actor_id = :actorId");
            params.addValue("actorId", actorId);
        }
        eq(sql, params, "module", module);
        eq(sql, params, "action", action);
        eq(sql, params, "event_type", eventType);
        eq(sql, params, "status", status);
        eq(sql, params, "severity", severity);
        eq(sql, params, "entity_type", entityType);
        eq(sql, params, "entity_id", entityId);
        if (ip != null) {
            sql.append(" AND e.ip_address LIKE :ip");
            params.addValue("ip", like(ip) + "%");
        }
        if (criticalOnly) {
            sql.append(" AND e.severity = 'CRITICAL'");
        }
        if (privilegedOnly) {
            sql.append(" AND e.privileged = true");
        }
        if (withChanges) {
            sql.append(" AND EXISTS (SELECT 1 FROM audit_entity_change c WHERE c.event_id = e.id)");
        }
        if (requestId != null) {
            sql.append(" AND CAST(e.request_id AS text) = :requestId");
            params.addValue("requestId", requestId);
        }
        if (q != null) {
            sql.append(" AND (e.description ILIKE :q OR e.actor_username ILIKE :q OR e.actor_name ILIKE :q"
                    + " OR e.entity_label ILIKE :q OR e.event_type ILIKE :q OR e.entity_id = :qExact"
                    + " OR CAST(e.request_id AS text) = :qExact)");
            params.addValue("q", "%" + like(q) + "%");
            params.addValue("qExact", q);
        }
        return sql.toString();
    }

    private static void eq(StringBuilder sql, MapSqlParameterSource params, String column, String value) {
        if (value != null) {
            sql.append(" AND e.").append(column).append(" = :").append(column);
            params.addValue(column, value);
        }
    }

    private static String like(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}

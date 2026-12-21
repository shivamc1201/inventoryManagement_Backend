package com.nector.userservice.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Inserts audit rows with plain JDBC. In a business transaction this runs on that transaction's connection, so a
 * rollback removes the audit rows too. Plain JDBC also keeps the audit tables out of Hibernate's change tracking.
 */
@Component
@Slf4j
class AuditWriter {

    private static final long RECHECK_MILLIS = 60_000;

    private final JdbcTemplate jdbc;
    private final ObjectMapper json = new ObjectMapper();
    private volatile boolean ready;
    private volatile long lastCheck;

    AuditWriter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** False until add_audit_tables.sql has been run. Then audit writes are skipped, with an error in the log. */
    boolean ready() {
        if (ready) {
            return true;
        }
        long now = System.currentTimeMillis();
        if (now - lastCheck < RECHECK_MILLIS) {
            return false;
        }
        lastCheck = now;
        try {
            Boolean found = jdbc.queryForObject(
                    "SELECT to_regclass('audit_event') IS NOT NULL AND to_regclass('audit_entity_change') IS NOT NULL",
                    Boolean.class);
            ready = Boolean.TRUE.equals(found);
        } catch (RuntimeException e) {
            log.error("Could not check for the audit tables", e);
        }
        if (!ready) {
            log.error("AUDIT TABLES ARE MISSING: run add_audit_tables.sql. Audit events are NOT being recorded.");
        }
        return ready;
    }

    long insertEvent(AuditEvent event, EventCatalog.Meta meta, ActorInfo actor, AuditContext ctx) {
        String requestId = ctx != null ? ctx.requestId : UUID.randomUUID().toString();
        Long id = jdbc.queryForObject(
                "INSERT INTO audit_event (request_id, actor_type, actor_id, actor_username, actor_name, actor_role, "
                        + "session_id, ip_address, user_agent, http_method, route, module, action, event_type, status, "
                        + "severity, privileged, entity_type, entity_id, entity_label, distributor_id, description, "
                        + "comments, failure_reason) "
                        + "VALUES (CAST(? AS uuid), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "RETURNING id",
                Long.class,
                requestId, actor.type(), actor.id(), cut(actor.username(), 100), cut(actor.name(), 150),
                cut(actor.role(), 50), actor.sessionId(),
                ctx != null ? ctx.ip : null, ctx != null ? ctx.userAgent : null,
                ctx != null ? ctx.httpMethod : null, ctx != null ? cut(ctx.route, 200) : null,
                meta.module(), meta.action(), cut(event.eventType, 80), event.status.name(), meta.severity(),
                meta.privileged(), cut(event.entityType, 60), cut(event.entityId, 60), cut(event.entityLabel, 200),
                event.distributorId, cut(event.description != null ? event.description : event.eventType, 500),
                event.comments, cut(event.failureReason, 300));
        if (ctx != null) {
            ctx.eventsWritten.incrementAndGet();
        }
        return id;
    }

    /** Inserts all the changes of one event in a single round trip. */
    void insertChanges(long eventId, List<EntityChange> changes) {
        List<Object[]> rows = new ArrayList<>(changes.size());
        for (EntityChange change : changes) {
            List<Map<String, Object>> fields = new ArrayList<>();
            for (EntityChange.Field field : change.fields.values()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("field", field.name());
                item.put("old", field.oldValue());
                item.put("new", field.newValue());
                item.put("masked", field.masked());
                fields.add(item);
            }
            try {
                rows.add(new Object[]{eventId, cut(change.entityType, 60), cut(change.entityId, 60),
                        change.type.name(), json.writeValueAsString(fields)});
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("Could not write audit changes", e);
            }
        }
        jdbc.batchUpdate("INSERT INTO audit_entity_change (event_id, entity_type, entity_id, change_type, changes) "
                + "VALUES (?, ?, ?, ?, CAST(? AS jsonb))", rows);
    }

    static String cut(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}

package com.nector.userservice.audit;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nector.userservice.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Read side of the audit trail. Only ever runs SELECT. */
@Service
@RequiredArgsConstructor
public class AuditQueryService {

    static final int MAX_PAGE_SIZE = 200;

    private static final Map<String, String> SORTABLE = Map.of(
            "occurredAt", "e.occurred_at", "user", "e.actor_username", "action", "e.action", "module", "e.module",
            "entity", "e.entity_type", "status", "e.status", "ip", "e.ip_address", "severity", "e.severity");

    private static final String EVENT_COLUMNS = "e.id, e.occurred_at, e.request_id, e.actor_type, e.actor_id, "
            + "e.actor_username, e.actor_name, e.actor_role, e.session_id, e.ip_address, e.user_agent, e.http_method, "
            + "e.route, e.module, e.action, e.event_type, e.status, e.severity, e.privileged, e.entity_type, "
            + "e.entity_id, e.entity_label, e.distributor_id, e.description, e.comments, e.failure_reason";

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper json = new ObjectMapper();

    public Map<String, Object> list(AuditFilter filter, int page, int size, String sort, String direction) {
        int pageSize = Math.max(1, Math.min(size, MAX_PAGE_SIZE));
        int pageNumber = Math.max(0, page);
        MapSqlParameterSource params = new MapSqlParameterSource();
        String where = filter.where(params);
        String column = SORTABLE.getOrDefault(sort == null ? "" : sort, "e.occurred_at");
        String order = "asc".equalsIgnoreCase(direction) ? "ASC" : "DESC";

        Long total = jdbc.queryForObject("SELECT count(*) FROM audit_event e" + where, params, Long.class);
        params.addValue("limit", pageSize).addValue("offset", (long) pageNumber * pageSize);
        List<Map<String, Object>> rows = jdbc.query(
                "SELECT " + EVENT_COLUMNS + " FROM audit_event e" + where + " ORDER BY " + column + " " + order
                        + ", e.id " + order + " LIMIT :limit OFFSET :offset",
                params, (rs, i) -> mapEvent(rs));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", rows);
        result.put("total", total == null ? 0 : total);
        result.put("page", pageNumber);
        result.put("size", pageSize);
        return result;
    }

    /** Rows for an export, newest first, never more than {@code limit}. */
    public List<Map<String, Object>> listForExport(AuditFilter filter, int limit) {
        MapSqlParameterSource params = new MapSqlParameterSource().addValue("limit", limit);
        String where = filter.where(params);
        return jdbc.query("SELECT " + EVENT_COLUMNS + " FROM audit_event e" + where
                + " ORDER BY e.occurred_at DESC, e.id DESC LIMIT :limit", params, (rs, i) -> mapEvent(rs));
    }

    public Map<String, Object> detail(long id) {
        List<Map<String, Object>> rows = jdbc.query("SELECT " + EVENT_COLUMNS + " FROM audit_event e WHERE e.id = :id",
                new MapSqlParameterSource("id", id), (rs, i) -> mapEvent(rs));
        if (rows.isEmpty()) {
            throw new BusinessException("Audit event not found: " + id);
        }
        Map<String, Object> event = rows.get(0);
        event.put("changes", changesOf(List.of(id), null, null).getOrDefault(id, List.of()));
        return event;
    }

    public Map<String, Object> summary(AuditFilter filter) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        String where = filter.where(params);
        Map<String, Object> counts = jdbc.queryForMap(
                "SELECT count(*) AS total,"
                        + " count(*) FILTER (WHERE e.module = 'AUTH' AND e.action = 'LOGIN' AND e.status = 'SUCCESS') AS logins,"
                        + " count(*) FILTER (WHERE e.module = 'AUTH' AND e.action = 'LOGIN' AND e.status <> 'SUCCESS') AS failed_logins,"
                        + " count(*) FILTER (WHERE e.action IN ('CREATE','UPDATE','DELETE')"
                        + " OR EXISTS (SELECT 1 FROM audit_entity_change c WHERE c.event_id = e.id)) AS data_changes,"
                        + " count(*) FILTER (WHERE e.action IN ('APPROVE','REJECT')) AS approvals,"
                        + " count(*) FILTER (WHERE e.privileged) AS admin_actions,"
                        + " count(*) FILTER (WHERE e.severity = 'CRITICAL') AS critical,"
                        + " count(*) FILTER (WHERE e.status <> 'SUCCESS') AS failures"
                        + " FROM audit_event e" + where, params);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", number(counts.get("total")));
        result.put("successfulLogins", number(counts.get("logins")));
        result.put("failedLogins", number(counts.get("failed_logins")));
        result.put("dataChanges", number(counts.get("data_changes")));
        result.put("approvalsAndRejections", number(counts.get("approvals")));
        result.put("adminActions", number(counts.get("admin_actions")));
        result.put("critical", number(counts.get("critical")));
        result.put("failures", number(counts.get("failures")));

        MapSqlParameterSource recentParams = new MapSqlParameterSource();
        String recentWhere = filter.where(recentParams) + " AND e.severity = 'CRITICAL'";
        result.put("recentCritical", jdbc.query("SELECT " + EVENT_COLUMNS + " FROM audit_event e" + recentWhere
                + " ORDER BY e.occurred_at DESC, e.id DESC LIMIT 5", recentParams, (rs, i) -> mapEvent(rs)));
        return result;
    }

    /** Everything that happened to one record, oldest last. */
    public List<Map<String, Object>> recordHistory(String entityType, String entityId) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("type", entityType).addValue("id", entityId);
        List<Map<String, Object>> events = jdbc.query("SELECT " + EVENT_COLUMNS + " FROM audit_event e"
                + " WHERE (e.entity_type = :type AND e.entity_id = :id) OR e.id IN"
                + " (SELECT c.event_id FROM audit_entity_change c WHERE c.entity_type = :type AND c.entity_id = :id)"
                + " ORDER BY e.occurred_at DESC, e.id DESC LIMIT 500", params, (rs, i) -> mapEvent(rs));
        List<Long> ids = new ArrayList<>();
        for (Map<String, Object> event : events) {
            ids.add(((Number) event.get("id")).longValue());
        }
        Map<Long, List<Map<String, Object>>> changes = changesOf(ids, entityType, entityId);
        for (Map<String, Object> event : events) {
            event.put("changes", changes.getOrDefault(((Number) event.get("id")).longValue(), List.of()));
        }
        return events;
    }

    public Map<String, Object> sessions(String state, int page, int size) {
        int pageSize = Math.max(1, Math.min(size, MAX_PAGE_SIZE));
        int pageNumber = Math.max(0, page);
        String stateClause = switch (state == null ? "all" : state) {
            case "active" -> " AND s.active = true AND (s.expires_at IS NULL OR s.expires_at > now())";
            case "ended" -> " AND (s.active = false OR s.expires_at <= now())";
            default -> "";
        };
        String from = " FROM user_sessions s"
                + " LEFT JOIN users u ON s.account_type = 'USER' AND u.id = s.user_id"
                + " LEFT JOIN sales_persons sp ON s.account_type = 'SALESPERSON' AND sp.id = s.user_id"
                + " WHERE s.account_type IS NOT NULL" + stateClause;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("limit", pageSize).addValue("offset", (long) pageNumber * pageSize);
        Long total = jdbc.queryForObject("SELECT count(*)" + from, params, Long.class);
        List<Map<String, Object>> rows = jdbc.query(
                "SELECT s.id, s.account_type, s.user_id, COALESCE(u.username, sp.username) AS username,"
                        + " COALESCE(u.first_name || ' ' || u.last_name, sp.name) AS name, s.ip_address, s.device_info,"
                        + " s.app_version, s.login_time, s.last_activity, s.expires_at, s.ended_at, s.end_reason, s.active"
                        + from + " ORDER BY s.login_time DESC, s.id DESC LIMIT :limit OFFSET :offset",
                params, (rs, i) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", rs.getLong("id"));
                    row.put("accountType", rs.getString("account_type"));
                    row.put("userId", rs.getLong("user_id"));
                    row.put("username", rs.getString("username"));
                    row.put("name", rs.getString("name"));
                    row.put("ip", rs.getString("ip_address"));
                    row.put("device", rs.getString("device_info"));
                    row.put("appVersion", rs.getString("app_version"));
                    row.put("loginTime", time(rs.getTimestamp("login_time")));
                    row.put("lastActivity", time(rs.getTimestamp("last_activity")));
                    row.put("expiresAt", time(rs.getTimestamp("expires_at")));
                    row.put("endedAt", time(rs.getTimestamp("ended_at")));
                    row.put("endReason", rs.getString("end_reason"));
                    Timestamp expires = rs.getTimestamp("expires_at");
                    row.put("active", rs.getBoolean("active") && (expires == null || expires.after(new Timestamp(
                            System.currentTimeMillis()))));
                    return row;
                });
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", rows);
        result.put("total", total == null ? 0 : total);
        result.put("page", pageNumber);
        result.put("size", pageSize);
        return result;
    }

    public Map<String, List<String>> facets() {
        Map<String, List<String>> result = new LinkedHashMap<>();
        result.put("modules", jdbc.getJdbcTemplate().queryForList("SELECT DISTINCT module FROM audit_event ORDER BY 1",
                String.class));
        result.put("actions", jdbc.getJdbcTemplate().queryForList("SELECT DISTINCT action FROM audit_event ORDER BY 1",
                String.class));
        result.put("statuses", List.of("SUCCESS", "FAILED", "DENIED"));
        result.put("severities", List.of("INFO", "SENSITIVE", "CRITICAL"));
        return result;
    }

    // ---- helpers ----

    private Map<Long, List<Map<String, Object>>> changesOf(List<Long> eventIds, String onlyType, String onlyId) {
        Map<Long, List<Map<String, Object>>> result = new LinkedHashMap<>();
        if (eventIds.isEmpty()) {
            return result;
        }
        MapSqlParameterSource params = new MapSqlParameterSource("ids", eventIds);
        String filter = "";
        if (onlyType != null) {
            filter = " AND entity_type = :type AND entity_id = :id";
            params.addValue("type", onlyType).addValue("id", onlyId);
        }
        jdbc.query("SELECT event_id, entity_type, entity_id, change_type, CAST(changes AS text) AS changes"
                + " FROM audit_entity_change WHERE event_id IN (:ids)" + filter + " ORDER BY id", params, rs -> {
            Map<String, Object> change = new LinkedHashMap<>();
            change.put("entityType", rs.getString("entity_type"));
            change.put("entityId", rs.getString("entity_id"));
            change.put("changeType", rs.getString("change_type"));
            change.put("fields", parseFields(rs.getString("changes")));
            result.computeIfAbsent(rs.getLong("event_id"), k -> new ArrayList<>()).add(change);
        });
        return result;
    }

    private List<Map<String, Object>> parseFields(String text) {
        try {
            return json.readValue(text, new TypeReference<>() { });
        } catch (Exception e) {
            return List.of();
        }
    }

    private static Map<String, Object> mapEvent(java.sql.ResultSet rs) throws java.sql.SQLException {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("id", rs.getLong("id"));
        event.put("occurredAt", time(rs.getTimestamp("occurred_at")));
        event.put("requestId", rs.getString("request_id"));
        event.put("actorType", rs.getString("actor_type"));
        event.put("actorId", rs.getObject("actor_id"));
        event.put("actorUsername", rs.getString("actor_username"));
        event.put("actorName", rs.getString("actor_name"));
        event.put("actorRole", rs.getString("actor_role"));
        event.put("sessionId", rs.getObject("session_id"));
        event.put("ip", rs.getString("ip_address"));
        event.put("userAgent", rs.getString("user_agent"));
        event.put("httpMethod", rs.getString("http_method"));
        event.put("route", rs.getString("route"));
        event.put("module", rs.getString("module"));
        event.put("action", rs.getString("action"));
        event.put("eventType", rs.getString("event_type"));
        event.put("status", rs.getString("status"));
        event.put("severity", rs.getString("severity"));
        event.put("privileged", rs.getBoolean("privileged"));
        event.put("entityType", rs.getString("entity_type"));
        event.put("entityId", rs.getString("entity_id"));
        event.put("entityLabel", rs.getString("entity_label"));
        event.put("distributorId", rs.getObject("distributor_id"));
        event.put("description", rs.getString("description"));
        event.put("comments", rs.getString("comments"));
        event.put("failureReason", rs.getString("failure_reason"));
        return event;
    }

    private static String time(Timestamp value) {
        return value == null ? null : Instant.ofEpochMilli(value.getTime()).toString();
    }

    private static long number(Object value) {
        return value instanceof Number n ? n.longValue() : 0;
    }

}

package com.nector.userservice.audit;

import com.nector.userservice.auth.AccessRefusedException;
import com.nector.userservice.auth.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** The audit trail for administrators. The trail itself can only be read: nothing here changes or deletes it. */
@RestController
@RequestMapping("/api/audit")
@RequiredArgsConstructor
public class AuditController {

    private final AuditAccess access;
    private final AuditQueryService queries;
    private final AuditExportService exports;
    private final AuditService audit;

    @GetMapping("/events")
    public Map<String, Object> events(@RequestParam Map<String, String> p,
                                      @RequestParam(defaultValue = "0") int page,
                                      @RequestParam(defaultValue = "25") int size,
                                      @RequestParam(required = false) String sort,
                                      @RequestParam(required = false) String dir) {
        access.requireViewer();
        return queries.list(filterOf(p), page, size, sort, dir);
    }

    @GetMapping("/events/{id}")
    public Map<String, Object> event(@PathVariable long id) {
        access.requireViewer();
        Map<String, Object> event = queries.detail(id);
        audit.record(AuditEvent.of("AUDIT.RECORD.VIEW").entity("AuditEvent", id, null)
                .description("Viewed audit event #" + id));
        return event;
    }

    @GetMapping("/summary")
    public Map<String, Object> summary(@RequestParam Map<String, String> p) {
        access.requireViewer();
        return queries.summary(filterOf(p));
    }

    @GetMapping("/records/{type}/{id}")
    public List<Map<String, Object>> record(@PathVariable String type, @PathVariable String id) {
        access.requireViewer();
        return queries.recordHistory(type, id);
    }

    @GetMapping("/sessions")
    public Map<String, Object> sessions(@RequestParam(defaultValue = "all") String state,
                                        @RequestParam(defaultValue = "0") int page,
                                        @RequestParam(defaultValue = "25") int size) {
        access.requireViewer();
        return queries.sessions(state, page, size);
    }

    @GetMapping("/facets")
    public Map<String, List<String>> facets() {
        access.requireViewer();
        return queries.facets();
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> export(@RequestParam Map<String, String> p,
                                         @RequestParam(defaultValue = "csv") String format) throws IOException {
        access.requireViewer();
        AuditFilter filter = filterOf(p);
        List<Map<String, Object>> rows = queries.listForExport(filter, AuditExportService.MAX_ROWS);
        boolean excel = "xlsx".equalsIgnoreCase(format);
        byte[] body = excel ? exports.xlsx(rows) : exports.csv(rows);

        audit.record(AuditEvent.of("AUDIT.EXPORT")
                .description("Exported " + rows.size() + " audit event(s) as " + (excel ? "Excel" : "CSV")
                        + (rows.size() >= AuditExportService.MAX_ROWS ? " (limited to the newest "
                        + AuditExportService.MAX_ROWS + ")" : ""))
                .comments(describe(p)));

        String stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(ZonedDateTime.now(ZoneOffset.UTC));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("audit-log-" + stamp + (excel ? ".xlsx" : ".csv")).build().toString())
                .contentType(excel
                        ? MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                        : MediaType.parseMediaType("text/csv;charset=UTF-8"))
                .body(body);
    }

    public record ClientExport(String report, String format, Integer rowCount) {
    }

    private static final Pattern REPORT_NAME = Pattern.compile("[\\p{L}\\p{N} _&/().,'-]{1,80}");
    private static final Set<String> EXPORT_FORMATS = Set.of("csv", "xlsx", "xls", "pdf", "print");
    private static final int CLIENT_EXPORTS_PER_WINDOW = 30;
    private static final long CLIENT_EXPORT_WINDOW_MILLIS = 10 * 60_000L;
    private final Map<Long, Deque<Long>> clientExportTimes = new ConcurrentHashMap<>();

    /**
     * Report exports are built in the browser, so the page tells the server they happened. The text is the browser's
     * own claim, so it is checked against a plain-name pattern and limited per person: an immutable log must not
     * be a place where anyone can write anything, in any quantity.
     */
    @PostMapping("/client-export")
    public Map<String, String> clientExport(@RequestBody ClientExport body) {
        AuthPrincipal actor = access.requireStaff();
        if (tooManyClientExports(actor.accountId())) {
            throw new AccessRefusedException(429, "TOO_MANY_REQUESTS", "Too many export notices. Try again later.");
        }
        String report = body.report() != null && REPORT_NAME.matcher(body.report().trim()).matches()
                ? body.report().trim() : "report";
        String format = body.format() != null && EXPORT_FORMATS.contains(body.format().toLowerCase(Locale.ROOT))
                ? body.format().toLowerCase(Locale.ROOT) : null;
        Integer rows = body.rowCount() != null && body.rowCount() >= 0 && body.rowCount() <= 10_000_000
                ? body.rowCount() : null;
        audit.record(AuditEvent.of("REPORTS.EXPORT")
                .description("Exported " + report + (rows != null ? " (" + rows + " rows)" : "")
                        + (format != null ? " as " + format : ""))
                .entity("Report", report, report));
        return Map.of("status", "recorded", "by", actor.username());
    }

    private boolean tooManyClientExports(Long accountId) {
        long now = System.currentTimeMillis();
        Deque<Long> times = clientExportTimes.computeIfAbsent(accountId, id -> new ArrayDeque<>());
        synchronized (times) {
            while (!times.isEmpty() && now - times.peekFirst() > CLIENT_EXPORT_WINDOW_MILLIS) {
                times.pollFirst();
            }
            if (times.size() >= CLIENT_EXPORTS_PER_WINDOW) {
                return true;
            }
            times.addLast(now);
            return false;
        }
    }

    private static AuditFilter filterOf(Map<String, String> p) {
        return AuditFilter.of(p.get("from"), p.get("to"), p.get("user"), p.get("actorType"),
                parseLong(p.get("actorId")), p.get("module"), p.get("action"), p.get("eventType"), p.get("status"),
                p.get("severity"), p.get("ip"), p.get("entityType"), p.get("entityId"),
                Boolean.parseBoolean(p.get("critical")), Boolean.parseBoolean(p.get("privileged")),
                p.get("requestId"), p.get("q")).onlyWithChanges(Boolean.parseBoolean(p.get("changes")));
    }

    private static Long parseLong(String value) {
        try {
            return value == null || value.isBlank() ? null : Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String describe(Map<String, String> p) {
        List<String> parts = new ArrayList<>();
        for (String key : List.of("from", "to", "user", "module", "action", "status", "severity", "ip", "entityType",
                "entityId", "critical", "q")) {
            String value = p.get(key);
            if (value != null && !value.isBlank()) {
                parts.add(key + "=" + value);
            }
        }
        return parts.isEmpty() ? "No filters" : "Filters: " + String.join(", ", parts);
    }
}

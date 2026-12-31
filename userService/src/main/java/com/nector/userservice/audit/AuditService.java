package com.nector.userservice.audit;

import com.nector.userservice.auth.AuthPrincipal;
import com.nector.userservice.auth.CurrentActor;
import com.nector.userservice.auth.RouteAccessPolicy.AccessClass;
import jakarta.persistence.EntityManagerFactory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Records audit events.
 * <p>
 * Inside a business transaction, events and field changes are held in memory and written just before the commit,
 * on the same connection, so the change and its audit rows succeed or fail together. Outside a transaction an
 * event is written at once.
 */
@Service
@Slf4j
public class AuditService {

    private static final Set<String> WRITE_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");

    record Pending(AuditEvent event, ActorInfo actor, AuditContext ctx) {
    }

    /** The most records one action itemises. A bulk action that touches more is recorded, with a note, not dropped. */
    static final int MAX_CHANGES = 1000;

    static final class TxBuffer {
        final List<Pending> events = new ArrayList<>();
        final List<EntityChange> changes = new ArrayList<>();
        final Map<Object, EntityChange> byEntity = new IdentityHashMap<>();
        /** Records that changed after the limit was reached. Only counted, so a huge import cannot exhaust memory. */
        final Set<Object> notItemised = Collections.newSetFromMap(new IdentityHashMap<>());
    }

    private final AuditWriter writer;
    private final ObjectProvider<EntityManagerFactory> entityManagerFactory;
    private final Map<Object, TxBuffer> buffers = Collections.synchronizedMap(new WeakHashMap<>());

    AuditService(AuditWriter writer, ObjectProvider<EntityManagerFactory> entityManagerFactory) {
        this.writer = writer;
        this.entityManagerFactory = entityManagerFactory;
    }

    /** Records an event. Distributor activity and unattributed calls to open routes are not recorded. */
    public void record(AuditEvent event) {
        AuditContext ctx = AuditContext.current();
        ActorInfo actor = event.actor != null ? event.actor : resolveActor(ctx);
        if (actor == null) {
            return;
        }
        Pending pending = new Pending(event, actor, ctx);
        Object key = transactionKey();
        if (key != null) {
            buffers.computeIfAbsent(key, k -> new TxBuffer()).events.add(pending);
        } else {
            writeNow(pending);
        }
    }

    /** The failure and refusal events, and the safety net for a write that left no other event. */
    public void recordRequestOutcome(int status, Exception failure) {
        AuditContext ctx = AuditContext.current();
        if (ctx == null || !WRITE_METHODS.contains(ctx.httpMethod)) {
            return;
        }
        AccessClass routeClass = ctx.routeClass;
        if (routeClass == null || routeClass == AccessClass.PUBLIC || routeClass == AccessClass.OPEN) {
            return;
        }
        String what = ctx.route != null && ctx.route.startsWith(ctx.httpMethod + " ") ? ctx.route : ctx.httpMethod + " " + ctx.route;
        if (status == 401 || status == 403) {
            record(AuditEvent.of("SYSTEM.REQUEST.REFUSED").description("Refused: " + what)
                    .denied("HTTP " + status));
        } else if (status >= 400 || failure != null) {
            // Only the kind of error: messages (SQL errors in particular) can contain the values that were being saved.
            String reason = failure != null ? failure.getClass().getSimpleName() + " (HTTP " + status + ")" : "HTTP " + status;
            record(AuditEvent.of("SYSTEM.REQUEST.FAILED").description("Failed: " + what).failed(reason));
        } else if (ctx.principal != null && ctx.eventsWritten() == 0) {
            record(AuditEvent.of("SYSTEM.REQUEST.WRITE")
                    .description(what + " completed; no record changes were captured"));
        }
    }

    // ---- change capture, called from the Hibernate interceptor ----

    TxBuffer bufferForChanges() {
        Object key = transactionKey();
        return key == null ? null : buffers.computeIfAbsent(key, k -> new TxBuffer());
    }

    /** Called by Hibernate just before the commit, after it has flushed every change. */
    void beforeCommit() {
        Object key = transactionKey();
        TxBuffer buffer = key == null ? null : buffers.remove(key);
        if (buffer != null) {
            write(buffer);
        }
    }

    void afterCompletion() {
        Object key = transactionKey();
        if (key != null) {
            buffers.remove(key);
        }
    }

    String identifierOf(Object entity) {
        try {
            Object id = entityManagerFactory.getObject().getPersistenceUnitUtil().getIdentifier(entity);
            return id == null ? null : String.valueOf(id);
        } catch (RuntimeException e) {
            return null;
        }
    }

    EntityManagerFactory factory() {
        return entityManagerFactory.getObject();
    }

    // ---- internals ----

    private void write(TxBuffer buffer) {
        if ((buffer.events.isEmpty() && buffer.changes.isEmpty()) || !writer.ready()) {
            return;
        }
        AuditContext ctx = AuditContext.current();
        Long attachTo = null;
        for (Pending pending : buffer.events) {
            long id = writer.insertEvent(pending.event, EventCatalog.of(pending.event), pending.actor, pending.ctx);
            if (attachTo == null) {
                attachTo = id;
            }
        }

        List<EntityChange> changes = new ArrayList<>();
        for (EntityChange change : buffer.changes) {
            if (!change.fields.isEmpty()) {
                if (change.entityId == null) {
                    change.entityId = identifierOf(change.entity);
                }
                changes.add(change);
            }
        }
        if (changes.isEmpty()) {
            return;
        }
        if (attachTo == null) {
            ActorInfo actor = resolveActor(ctx);
            if (actor == null) {
                return;
            }
            AuditEvent auto = automaticEvent(changes);
            attachTo = writer.insertEvent(auto, EventCatalog.of(auto), actor, ctx);
        }
        writer.insertChanges(attachTo, changes);

        if (!buffer.notItemised.isEmpty()) {
            ActorInfo actor = buffer.events.isEmpty() ? resolveActor(ctx) : buffer.events.get(0).actor();
            if (actor != null) {
                AuditEvent note = AuditEvent.of("SYSTEM.AUDIT.TRUNCATED")
                        .description("This action changed " + buffer.notItemised.size() + " more record(s) than the "
                                + MAX_CHANGES + " the audit log itemises");
                writer.insertEvent(note, EventCatalog.of(note), actor, ctx);
            }
        }
    }

    private AuditEvent automaticEvent(List<EntityChange> changes) {
        EntityChange first = changes.get(0);
        String action = switch (first.type) {
            case CREATE -> "CREATE";
            case DELETE -> "DELETE";
            default -> "UPDATE";
        };
        String verb = switch (first.type) {
            case CREATE -> "Created";
            case DELETE -> "Deleted";
            case SOFT_DELETE -> "Deactivated";
            default -> "Updated";
        };
        boolean sensitive = false;
        boolean privileged = false;
        for (EntityChange change : changes) {
            sensitive |= EventCatalog.sensitiveEntity(change.entityType) || change.type == EntityChange.Type.DELETE;
            privileged |= EventCatalog.privilegedEntity(change.entityType);
        }
        String module = EventCatalog.moduleOf(first.entityType);
        String more = changes.size() > 1 ? " and " + (changes.size() - 1) + " related record(s)" : "";
        return AuditEvent.of(module + "." + EventCatalog.upperSnake(first.entityType) + "." + action)
                .entity(first.entityType, first.entityId, null)
                .description(verb + " " + first.entityType + " #" + first.entityId + more)
                .severity(sensitive ? "SENSITIVE" : "INFO", privileged);
    }

    private void writeNow(Pending pending) {
        try {
            if (writer.ready()) {
                writer.insertEvent(pending.event, EventCatalog.of(pending.event), pending.actor, pending.ctx);
            }
        } catch (RuntimeException e) {
            log.error("Could not record audit event {}", pending.event.eventType, e);
        }
    }

    private ActorInfo resolveActor(AuditContext ctx) {
        AuthPrincipal principal = CurrentActor.get().orElse(ctx != null ? ctx.principal : null);
        if (principal != null) {
            return ActorInfo.of(principal);
        }
        if (ctx == null) {
            return ActorInfo.system();
        }
        AccessClass routeClass = ctx.routeClass;
        return routeClass == AccessClass.STAFF || routeClass == AccessClass.SALESPERSON
                ? ActorInfo.anonymous(null) : null;
    }

    private Object transactionKey() {
        try {
            if (!TransactionSynchronizationManager.isActualTransactionActive()
                    || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
                return null;
            }
            return TransactionSynchronizationManager.getResource(entityManagerFactory.getObject());
        } catch (RuntimeException e) {
            return null;
        }
    }
}

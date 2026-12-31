package com.nector.userservice.audit;

import lombok.extern.slf4j.Slf4j;
import org.hibernate.Hibernate;
import org.hibernate.Interceptor;
import org.hibernate.Transaction;
import org.hibernate.type.Type;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Watches every record Hibernate saves, changes or deletes, and keeps the before and after values for the audit
 * trail. Nothing is written here; {@link AuditService} writes just before the commit.
 */
@Component
@Slf4j
public class AuditChangeInterceptor implements Interceptor {

    private static final String SKIP = new String("skip");
    private static final int MAX_VALUE = 500;

    private final ObjectProvider<AuditService> auditProvider;

    AuditChangeInterceptor(ObjectProvider<AuditService> auditProvider) {
        this.auditProvider = auditProvider;
    }

    @Override
    public boolean onPersist(Object entity, Object id, Object[] state, String[] names, Type[] types) {
        track(entity, id, null, state, names, types, EntityChange.Type.CREATE);
        return false;
    }

    @Override
    public boolean onFlushDirty(Object entity, Object id, Object[] current, Object[] previous, String[] names,
                                Type[] types) {
        track(entity, id, previous, current, names, types, EntityChange.Type.UPDATE);
        return false;
    }

    @Override
    public void onRemove(Object entity, Object id, Object[] state, String[] names, Type[] types) {
        track(entity, id, state, null, names, types, EntityChange.Type.DELETE);
    }

    @Override
    public void beforeTransactionCompletion(Transaction tx) {
        auditProvider.getObject().beforeCommit();
    }

    @Override
    public void afterTransactionCompletion(Transaction tx) {
        auditProvider.getObject().afterCompletion();
    }

    private void track(Object entity, Object id, Object[] before, Object[] after, String[] names, Type[] types,
                       EntityChange.Type type) {
        try {
            Class<?> entityClass = Hibernate.getClass(entity);
            String entityType = entityClass.getSimpleName();
            if (isExcluded(entityType)) {
                return;
            }
            AuditService audit = auditProvider.getObject();
            AuditService.TxBuffer buffer = audit.bufferForChanges();
            if (buffer == null) {
                return;
            }

            Map<String, EntityChange.Field> fields = new LinkedHashMap<>();
            for (int i = 0; i < names.length; i++) {
                if (FieldMasker.isNoise(names[i])) {
                    continue;
                }
                String oldValue = before == null ? null : display(audit, before[i], types[i]);
                String newValue = after == null ? null : display(audit, after[i], types[i]);
                if (oldValue == SKIP || newValue == SKIP || Objects.equals(oldValue, newValue)) {
                    continue;
                }
                Optional<FieldMasker.Masked> maskedNew = FieldMasker.apply(names[i], newValue);
                Optional<FieldMasker.Masked> maskedOld = FieldMasker.apply(names[i], oldValue);
                if (maskedNew.isEmpty() || maskedOld.isEmpty()) {
                    continue;
                }
                fields.put(names[i], new EntityChange.Field(names[i], maskedOld.get().value(),
                        maskedNew.get().value(), maskedNew.get().masked() || maskedOld.get().masked()));
            }

            EntityChange.Type changeType = type;
            if (type == EntityChange.Type.UPDATE && isSoftDelete(fields)) {
                changeType = EntityChange.Type.SOFT_DELETE;
            }

            EntityChange existing = buffer.byEntity.get(entity);
            if (existing == null && buffer.changes.size() >= AuditService.MAX_CHANGES) {
                buffer.notItemised.add(entity);
                return;
            }
            if (existing == null) {
                EntityChange change = new EntityChange(entity, entityType, id == null ? null : String.valueOf(id),
                        changeType);
                change.fields.putAll(fields);
                buffer.byEntity.put(entity, change);
                buffer.changes.add(change);
            } else if (existing.type == EntityChange.Type.CREATE && type == EntityChange.Type.DELETE) {
                // created and deleted inside one transaction: nothing was ever visible
                buffer.byEntity.remove(entity);
                buffer.changes.remove(existing);
            } else {
                existing.merge(fields, changeType);
            }
        } catch (RuntimeException e) {
            // Describing a change must never break the business operation; the request-level safety net still fires.
            log.error("Could not capture a change for the audit trail", e);
        }
    }

    private static boolean isExcluded(String entityType) {
        // Chat keeps its own history and admin access log; copying message text into the audit trail would expose it there.
        return entityType.contains("UserSession") || entityType.contains("AuditLog") || entityType.startsWith("Chat");
    }

    private static boolean isSoftDelete(Map<String, EntityChange.Field> fields) {
        for (EntityChange.Field field : fields.values()) {
            String name = field.name().toLowerCase();
            if ((name.equals("active") || name.equals("isactive")) && "false".equals(field.newValue())) {
                return true;
            }
            if ((name.equals("deleted") || name.equals("isdeleted")) && "true".equals(field.newValue())) {
                return true;
            }
        }
        return false;
    }

    private static String display(AuditService audit, Object value, Type type) {
        if (value == null) {
            return null;
        }
        if (type != null && type.isCollectionType()) {
            return SKIP;
        }
        if (value instanceof byte[] || value instanceof java.sql.Blob || value instanceof java.sql.Clob) {
            return SKIP;
        }
        if (type != null && type.isEntityType()) {
            String id = audit.identifierOf(value);
            return Hibernate.getClass(value).getSimpleName() + (id == null ? "" : "#" + id);
        }
        String text = value instanceof BigDecimal number
                ? number.stripTrailingZeros().toPlainString() : String.valueOf(value);
        return text.length() <= MAX_VALUE ? text : text.substring(0, MAX_VALUE);
    }
}

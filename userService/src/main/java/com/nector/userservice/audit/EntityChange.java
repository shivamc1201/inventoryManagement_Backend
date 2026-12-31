package com.nector.userservice.audit;

import java.util.LinkedHashMap;
import java.util.Map;

/** What happened to one record during one transaction. */
final class EntityChange {

    enum Type { CREATE, UPDATE, SOFT_DELETE, DELETE }

    record Field(String name, String oldValue, String newValue, boolean masked) {
    }

    final Object entity;
    final String entityType;
    String entityId;
    Type type;
    final Map<String, Field> fields = new LinkedHashMap<>();

    EntityChange(Object entity, String entityType, String entityId, Type type) {
        this.entity = entity;
        this.entityType = entityType;
        this.entityId = entityId;
        this.type = type;
    }

    /** Folds a later change to the same record in the same transaction into this one. */
    void merge(Map<String, Field> later, Type laterType) {
        for (Field field : later.values()) {
            Field existing = fields.get(field.name());
            String oldValue = existing != null ? existing.oldValue() : field.oldValue();
            if (java.util.Objects.equals(oldValue, field.newValue())) {
                fields.remove(field.name());
            } else {
                fields.put(field.name(), new Field(field.name(), oldValue, field.newValue(), field.masked()));
            }
        }
        if (laterType == Type.DELETE) {
            type = Type.DELETE;
        } else if (type == Type.UPDATE && laterType == Type.SOFT_DELETE) {
            type = Type.SOFT_DELETE;
        }
    }
}

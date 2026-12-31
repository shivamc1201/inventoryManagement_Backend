package com.nector.userservice.audit;

/**
 * One audited action. Callers describe what happened; who did it, from where and when are filled in by the server.
 * The only exception is {@link #asActor}, used by sign-in and sign-out, where no session exists yet or any more.
 */
public final class AuditEvent {

    public enum Status { SUCCESS, FAILED, DENIED }

    final String eventType;
    Status status = Status.SUCCESS;
    String entityType;
    String entityId;
    String entityLabel;
    String description;
    String comments;
    String failureReason;
    Long distributorId;
    ActorInfo actor;
    String severity;
    Boolean privileged;

    private AuditEvent(String eventType) {
        this.eventType = eventType;
    }

    /** @param eventType MODULE.THING.ACTION, for example HR.ONBOARDING.APPROVE */
    public static AuditEvent of(String eventType) {
        return new AuditEvent(eventType);
    }

    public AuditEvent entity(String type, Object id, String label) {
        this.entityType = type;
        this.entityId = id == null ? null : String.valueOf(id);
        this.entityLabel = label;
        return this;
    }

    public AuditEvent description(String description) {
        this.description = description;
        return this;
    }

    public AuditEvent comments(String comments) {
        this.comments = comments;
        return this;
    }

    public AuditEvent distributor(Long distributorId) {
        this.distributorId = distributorId;
        return this;
    }

    public AuditEvent failed(String reason) {
        this.status = Status.FAILED;
        this.failureReason = reason;
        return this;
    }

    public AuditEvent denied(String reason) {
        this.status = Status.DENIED;
        this.failureReason = reason;
        return this;
    }

    AuditEvent severity(String severity, boolean privileged) {
        this.severity = severity;
        this.privileged = privileged;
        return this;
    }

    /** For sign-in, failed sign-in and sign-out only. */
    public AuditEvent asActor(ActorInfo actor) {
        this.actor = actor;
        return this;
    }
}

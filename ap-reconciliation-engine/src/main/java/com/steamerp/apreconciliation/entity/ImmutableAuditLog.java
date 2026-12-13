package com.steamerp.apreconciliation.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PreRemove;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@Entity
@Immutable
@Table(name = "immutable_audit_logs")
public class ImmutableAuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "audit_code", nullable = false, unique = true, length = 64)
    private String auditCode;

    @Column(name = "entity_type", nullable = false, length = 64)
    private String entityType;

    @Column(name = "reference_number", nullable = false, length = 100)
    private String referenceNumber;

    @Column(name = "action", nullable = false, length = 64)
    private String action;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "snapshot_before", columnDefinition = "jsonb")
    private Map<String, Object> snapshotBefore = new LinkedHashMap<>();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "snapshot_after", columnDefinition = "jsonb")
    private Map<String, Object> snapshotAfter = new LinkedHashMap<>();

    @Column(name = "previous_hash", nullable = false, length = 128)
    private String previousHash;

    @Column(name = "current_hash", nullable = false, length = 128)
    private String currentHash;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public ImmutableAuditLog() {
    }

    @PreUpdate
    public void onPreUpdate() {
        throw new UnsupportedOperationException("immutable_audit_logs is append-only; UPDATE is prohibited");
    }

    @PreRemove
    public void onPreRemove() {
        throw new UnsupportedOperationException("immutable_audit_logs is append-only; DELETE is prohibited");
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getAuditCode() {
        return auditCode;
    }

    public void setAuditCode(String auditCode) {
        this.auditCode = auditCode;
    }

    public String getEntityType() {
        return entityType;
    }

    public void setEntityType(String entityType) {
        this.entityType = entityType;
    }

    public String getReferenceNumber() {
        return referenceNumber;
    }

    public void setReferenceNumber(String referenceNumber) {
        this.referenceNumber = referenceNumber;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public Map<String, Object> getSnapshotBefore() {
        return snapshotBefore;
    }

    public void setSnapshotBefore(Map<String, Object> snapshotBefore) {
        this.snapshotBefore = snapshotBefore != null ? snapshotBefore : new LinkedHashMap<>();
    }

    public Map<String, Object> getSnapshotAfter() {
        return snapshotAfter;
    }

    public void setSnapshotAfter(Map<String, Object> snapshotAfter) {
        this.snapshotAfter = snapshotAfter != null ? snapshotAfter : new LinkedHashMap<>();
    }

    public String getPreviousHash() {
        return previousHash;
    }

    public void setPreviousHash(String previousHash) {
        this.previousHash = previousHash;
    }

    public String getCurrentHash() {
        return currentHash;
    }

    public void setCurrentHash(String currentHash) {
        this.currentHash = currentHash;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}

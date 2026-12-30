package com.zeti.uba.model.entity;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "analysis_inputs", schema = "public")
public class AnalysisInput {
    public enum Role {
        CURRENT, CONTEXT
    }

    @EmbeddedId
    private AnalysisInputId id;

    @Column(name = "audit_session_key", updatable = false)
    private UUID auditSessionKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "input_role", nullable = false, updatable = false, length = 30)
    private Role inputRole;

    @Column(name = "cited", nullable = false)
    private boolean cited;

    protected AnalysisInput() {
    }

    public AnalysisInput(UUID jobId, UUID eventId, UUID auditSessionKey, Role inputRole) {
        this.id = new AnalysisInputId(jobId, eventId);
        this.inputRole = Objects.requireNonNull(inputRole, "inputRole");
        if (inputRole == Role.CURRENT && auditSessionKey == null) {
            throw new IllegalArgumentException("CURRENT input requires an audit session key");
        }
        this.auditSessionKey = auditSessionKey;
    }

    public AnalysisInputId getId() {
        return id;
    }

    public UUID getAuditSessionKey() {
        return auditSessionKey;
    }

    public Role getInputRole() {
        return inputRole;
    }

    public boolean isCited() {
        return cited;
    }
}

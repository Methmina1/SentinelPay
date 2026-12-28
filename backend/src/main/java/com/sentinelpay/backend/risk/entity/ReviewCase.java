package com.sentinelpay.backend.risk.entity;

import com.sentinelpay.backend.risk.enums.ReviewCaseStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Analyst review case for HOLD decisions; derived from the existing cases table. */
@Entity
@Table(name = "cases")
public class ReviewCase {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "transfer_id", nullable = false, updatable = false, unique = true)
    private UUID transferId;

    @Column(name = "assigned_user_id")
    private UUID assignedUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private ReviewCaseStatus status;

    @Column(name = "resolution_note")
    private String resolutionNote;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    protected ReviewCase() {
        // Required by JPA
    }

    private ReviewCase(UUID transferId, ReviewCaseStatus status, UUID assignedUserId,
                       String resolutionNote, Instant createdAt, Instant resolvedAt) {
        this.transferId = Objects.requireNonNull(transferId, "Transfer ID is required");
        this.status = Objects.requireNonNull(status, "Case status is required");
        this.assignedUserId = assignedUserId;
        this.resolutionNote = resolutionNote;
        this.createdAt = Objects.requireNonNull(createdAt, "Creation time is required");
        this.resolvedAt = resolvedAt;
    }

    /** Creates the only case state this module is allowed to create. */
    public static ReviewCase open(UUID transferId, Instant createdAt) {
        return new ReviewCase(transferId, ReviewCaseStatus.OPEN, null, null, createdAt, null);
    }

    /** Assigns an OPEN case to an authorized analyst. */
    public void assignTo(UUID analystUserId) {
        requireOpen("assigned");
        this.assignedUserId = Objects.requireNonNull(analystUserId, "Analyst user ID is required");
    }

    /** Records an approval decision on an OPEN case. */
    public void approve(UUID analystUserId, String resolutionNote, Instant resolvedAt) {
        resolve(ReviewCaseStatus.APPROVED, analystUserId, resolutionNote, resolvedAt);
    }

    /** Records a rejection decision on an OPEN case. */
    public void reject(UUID analystUserId, String resolutionNote, Instant resolvedAt) {
        resolve(ReviewCaseStatus.REJECTED, analystUserId, resolutionNote, resolvedAt);
    }

    private void resolve(
            ReviewCaseStatus target,
            UUID analystUserId,
            String resolutionNote,
            Instant resolvedAt
    ) {
        requireOpen("resolved");
        if (analystUserId == null || resolutionNote == null || resolutionNote.isBlank() || resolvedAt == null) {
            throw new IllegalArgumentException("Reviewer, resolution note and resolution time are required");
        }
        this.status = target;
        this.assignedUserId = analystUserId;
        this.resolutionNote = resolutionNote;
        this.resolvedAt = resolvedAt;
    }

    private void requireOpen(String action) {
        if (status != ReviewCaseStatus.OPEN) {
            throw new IllegalStateException("Only an open case can be " + action);
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getTransferId() {
        return transferId;
    }

    public UUID getAssignedUserId() {
        return assignedUserId;
    }

    public ReviewCaseStatus getStatus() {
        return status;
    }

    public String getResolutionNote() {
        return resolutionNote;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }
}

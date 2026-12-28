package com.sentinelpay.backend.risk.entity;

import com.sentinelpay.backend.risk.enums.AccountHoldStatus;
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

/** Reservation against a sender account, derived from the existing account_holds table. */
@Entity
@Table(name = "account_holds")
public class AccountHold {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "transfer_id", nullable = false, updatable = false, unique = true)
    private UUID transferId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private AccountHoldStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    protected AccountHold() {
        // Required by JPA
    }

    private AccountHold(UUID transferId, AccountHoldStatus status, Instant createdAt, Instant closedAt) {
        this.transferId = Objects.requireNonNull(transferId, "Transfer ID is required");
        this.status = Objects.requireNonNull(status, "Hold status is required");
        this.createdAt = Objects.requireNonNull(createdAt, "Creation time is required");
        this.closedAt = closedAt;
    }

    /** Creates the only hold state this module is allowed to create. */
    public static AccountHold active(UUID transferId, Instant createdAt) {
        return new AccountHold(transferId, AccountHoldStatus.ACTIVE, createdAt, null);
    }

    /** Captures an ACTIVE hold when the held transfer settles. */
    public void capture(Instant closedAt) {
        close(AccountHoldStatus.CAPTURED, closedAt);
    }

    /** Releases an ACTIVE hold when the held transfer is rejected. */
    public void release(Instant closedAt) {
        close(AccountHoldStatus.RELEASED, closedAt);
    }

    private void close(AccountHoldStatus target, Instant closedAt) {
        if (status != AccountHoldStatus.ACTIVE) {
            throw new IllegalStateException("Only an active hold can be closed");
        }
        if (closedAt == null) {
            throw new IllegalArgumentException("Hold close time is required");
        }
        this.status = target;
        this.closedAt = closedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTransferId() {
        return transferId;
    }

    public AccountHoldStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getClosedAt() {
        return closedAt;
    }
}

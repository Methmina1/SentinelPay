package com.sentinelpay.backend.transfer.entity;

import com.sentinelpay.backend.transfer.enums.TransferKind;
import com.sentinelpay.backend.transfer.enums.TransferStatus;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "transfers")
public class Transfer {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "sender_account_id", nullable = false, updatable = false)
    private UUID senderAccountId;

    @Column(name = "recipient_account_id", nullable = false, updatable = false)
    private UUID recipientAccountId;

    @Column(name = "amount_minor", nullable = false, updatable = false)
    private long amountMinor;

    @Enumerated(EnumType.STRING)
    @Column(
            name = "transfer_kind",
            nullable = false,
            length = 20,
            updatable = false
    )
    private TransferKind transferKind;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private TransferStatus status;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    protected Transfer() {
        // Required by JPA
    }

    private Transfer(
            UUID senderAccountId,
            UUID recipientAccountId,
            long amountMinor,
            TransferKind transferKind
    ) {
        this.senderAccountId = senderAccountId;
        this.recipientAccountId = recipientAccountId;
        this.amountMinor = amountMinor;
        this.transferKind = transferKind;
        this.status = TransferStatus.REQUESTED;
    }

    public static Transfer createWalletTransfer(
            UUID senderAccountId,
            UUID recipientAccountId,
            long amountMinor
    ) {
        Objects.requireNonNull(senderAccountId, "Sender account ID is required");
        Objects.requireNonNull(recipientAccountId, "Recipient account ID is required");

        if (senderAccountId.equals(recipientAccountId)) {
            throw new IllegalArgumentException(
                    "Sender and recipient accounts must be different"
            );
        }
        if (amountMinor <= 0) {
            throw new IllegalArgumentException(
                    "Transfer amount must be positive"
            );
        }

        return new Transfer(
                senderAccountId,
                recipientAccountId,
                amountMinor,
                TransferKind.WALLET_TRANSFER
        );
    }

    public void markCompleted(Instant completedAt) {
        requireRequested("completed");
        if (completedAt == null) {
            throw new IllegalArgumentException("Completion time is required");
        }
        this.status = TransferStatus.COMPLETED;
        this.completedAt = completedAt;
    }

    public void markPendingVerification() {
        requireRequested("pending verification");
        this.status = TransferStatus.PENDING_VERIFICATION;
    }

    public void markPendingReview() {
        requireRequested("pending review");
        this.status = TransferStatus.PENDING_REVIEW;
    }

    public void markBlocked() {
        requireRequested("blocked");
        this.status = TransferStatus.BLOCKED;
    }

    /** Completes a transfer that was held for analyst approval. */
    public void markApproved(Instant completedAt) {
        if (status != TransferStatus.PENDING_REVIEW) {
            throw new IllegalStateException("Only a pending review transfer can be approved");
        }
        if (completedAt == null) {
            throw new IllegalArgumentException("Completion time is required");
        }
        this.status = TransferStatus.COMPLETED;
        this.completedAt = completedAt;
    }

    /**
     * Rejects a transfer held for manual review. The schema's ck_transfer_completion
     * requires completed_at to remain NULL for every non-settled status, including REJECTED.
     */
    public void markRejected() {
        if (status != TransferStatus.PENDING_REVIEW) {
            throw new IllegalStateException("Only a pending review transfer can be rejected");
        }
        this.status = TransferStatus.REJECTED;
    }

    private void requireRequested(String target) {
        if (status != TransferStatus.REQUESTED) {
            throw new IllegalStateException(
                    "Only a requested transfer can be marked " + target
            );
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getSenderAccountId() {
        return senderAccountId;
    }

    public UUID getRecipientAccountId() {
        return recipientAccountId;
    }

    public long getAmountMinor() {
        return amountMinor;
    }

    public TransferKind getTransferKind() {
        return transferKind;
    }

    public TransferStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }
}


package com.sentinelpay.backend.ledger.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Immutable
@Table(name = "ledger_transactions")
public class LedgerTransaction {

    public enum PostingType {
        ORIGINAL,
        REVERSAL
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(
            name = "transfer_id",
            nullable = false,
            updatable = false
    )
    private UUID transferId;

    @Enumerated(EnumType.STRING)
    @Column(
            name = "posting_type",
            nullable = false,
            length = 12,
            updatable = false
    )
    private PostingType postingType;

    @Column(
            name = "reverses_ledger_transaction_id",
            updatable = false
    )
    private UUID reversesLedgerTransactionId;

    @Column(
            name = "creation_xid",
            nullable = false,
            insertable = false,
            updatable = false
    )
    private Long creationXid;

    @Column(
            name = "created_at",
            nullable = false,
            insertable = false,
            updatable = false
    )
    private Instant createdAt;

    protected LedgerTransaction() {

    }

    private LedgerTransaction(
            UUID transferId,
            PostingType postingType,
            UUID reversesLedgerTransactionId
    ) {
        this.transferId = Objects.requireNonNull(
                transferId,
                "Transfer ID is required"
        );

        this.postingType = Objects.requireNonNull(
                postingType,
                "Posting type is required"
        );

        this.reversesLedgerTransactionId =
                reversesLedgerTransactionId;
    }

    // Create an original financial posting
    public static LedgerTransaction original(
            UUID transferId
    ) {
        return new LedgerTransaction(
                transferId,
                PostingType.ORIGINAL,
                null
        );
    }

    // Create a reversal of a previous posting
    public static LedgerTransaction reversal(
            UUID transferId,
            UUID originalLedgerTransactionId
    ) {
        Objects.requireNonNull(
                originalLedgerTransactionId,
                "Original ledger transaction ID is required"
        );

        return new LedgerTransaction(
                transferId,
                PostingType.REVERSAL,
                originalLedgerTransactionId
        );
    }

    public UUID getId() {
        return id;
    }

    public UUID getTransferId() {
        return transferId;
    }

    public PostingType getPostingType() {
        return postingType;
    }

    public UUID getReversesLedgerTransactionId() {
        return reversesLedgerTransactionId;
    }

    public Long getCreationXid() {
        return creationXid;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}


package com.sentinelpay.backend.ledger.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Immutable
@Table(name = "ledger_entries")
public class LedgerEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(
            name = "ledger_transaction_id",
            nullable = false,
            updatable = false
    )
    private UUID ledgerTransactionId;

    @Column(
            name = "account_id",
            nullable = false,
            updatable = false
    )
    private UUID accountId;

    @Column(
            name = "amount_delta_minor",
            nullable = false,
            updatable = false
    )
    private long amountDeltaMinor;

    @Column(
            name = "created_at",
            nullable = false,
            insertable = false,
            updatable = false
    )
    private Instant createdAt;

    protected LedgerEntry() {
        // Required by JPA
    }

    private LedgerEntry(
            UUID ledgerTransactionId,
            UUID accountId,
            long amountDeltaMinor
    ) {
        this.ledgerTransactionId = Objects.requireNonNull(
                ledgerTransactionId,
                "Ledger transaction ID is required"
        );

        this.accountId = Objects.requireNonNull(
                accountId,
                "Account ID is required"
        );

        if (amountDeltaMinor == 0) {
            throw new IllegalArgumentException(
                    "Ledger amount cannot be zero"
            );
        }

        this.amountDeltaMinor = amountDeltaMinor;
    }

    // Money leaving an account
    public static LedgerEntry debit(
            UUID ledgerTransactionId,
            UUID accountId,
            long amountMinor
    ) {
        validatePositiveAmount(amountMinor);

        return new LedgerEntry(
                ledgerTransactionId,
                accountId,
                -amountMinor
        );
    }

    // Money entering an account
    public static LedgerEntry credit(
            UUID ledgerTransactionId,
            UUID accountId,
            long amountMinor
    ) {
        validatePositiveAmount(amountMinor);

        return new LedgerEntry(
                ledgerTransactionId,
                accountId,
                amountMinor
        );
    }

    private static void validatePositiveAmount(
            long amountMinor
    ) {
        if (amountMinor <= 0) {
            throw new IllegalArgumentException(
                    "Amount must be greater than zero"
            );
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getLedgerTransactionId() {
        return ledgerTransactionId;
    }

    public UUID getAccountId() {
        return accountId;
    }

    public long getAmountDeltaMinor() {
        return amountDeltaMinor;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}

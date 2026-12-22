package com.sentinelpay.backend.risk.model;

import com.sentinelpay.backend.transfer.enums.TransferKind;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Immutable set of facts available at the moment a transfer is evaluated.
 *
 * <p>All historical counts/totals are collected strictly before the current
 * transfer's creation timestamp and exclude the current transfer itself. The
 * available balance is the pre-hold, pre-ledger value read while the sender
 * account row is locked by TransferService.</p>
 *
 * <p>This type is internal: it is never exposed by a customer-facing endpoint.</p>
 */
public record RiskFeatureSnapshot(
        UUID transferId,
        UUID senderAccountId,
        UUID recipientAccountId,
        long amountMinor,
        String currencyCode,
        TransferKind transferKind,
        Instant createdAt,

        long outgoingCount5m,
        long outgoingCount1h,
        long outgoingAmount1hMinor,
        long historicalOutgoingCount,
        BigDecimal historicalAverageAmountMinor,
        long availableBalanceMinor,

        boolean recipientSeenBefore,
        long recipientInboundCount1h,
        int transactionHourUtc,

        Long structuringLowerMinor,
        Long structuringUpperMinor,
        long nearThresholdPriorCount
) {

    public RiskFeatureSnapshot {
        if (transferId == null || senderAccountId == null || recipientAccountId == null) {
            throw new IllegalArgumentException("Transfer and account IDs are required");
        }
        if (currencyCode == null || currencyCode.isBlank()) {
            throw new IllegalArgumentException("Currency code is required");
        }
        if (transferKind == null || createdAt == null) {
            throw new IllegalArgumentException("Transfer kind and creation time are required");
        }
        if (historicalAverageAmountMinor == null) {
            historicalAverageAmountMinor = BigDecimal.ZERO;
        }
    }

    /** Convenience factory for rule unit tests with no historical activity. */
    public static RiskFeatureSnapshot minimal(
            UUID transferId,
            UUID senderAccountId,
            UUID recipientAccountId,
            long amountMinor,
            String currencyCode,
            Instant createdAt,
            long availableBalanceMinor
    ) {
        return new RiskFeatureSnapshot(
                transferId,
                senderAccountId,
                recipientAccountId,
                amountMinor,
                currencyCode,
                TransferKind.WALLET_TRANSFER,
                createdAt,
                0, 0, 0, 0,
                BigDecimal.ZERO,
                availableBalanceMinor,
                false, 0, 0,
                null, null, 0
        );
    }
}

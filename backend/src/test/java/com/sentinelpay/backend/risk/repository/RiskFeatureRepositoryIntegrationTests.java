package com.sentinelpay.backend.risk.repository;

import com.sentinelpay.backend.risk.RiskIntegrationTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Real PostgreSQL verification of historical feature queries (A5, B5, B6, P1–P3). */
class RiskFeatureRepositoryIntegrationTests extends RiskIntegrationTestSupport {

    private static final Instant REFERENCE = Instant.parse("2026-01-15T12:00:00Z");

    @Autowired private RiskFeatureRepository repository;

    @Test
    void a5CurrentTransferFutureTransfersAndPendingStatusesAreExcludedFromBaseline() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 50_000_000);

        for (int i = 0; i < 5; i++) {
            completedWalletTransfer(sender, recipient, 10_000,
                    REFERENCE.minusSeconds(7200 + i * 60), "COMPLETED");
        }
        completedWalletTransfer(sender, recipient, 10_000,
                REFERENCE.minusSeconds(10800), "REVERSED");

        UUID current = nonQualifyingTransfer(sender, recipient, 9_999_999, REFERENCE, "REQUESTED");
        nonQualifyingTransfer(sender, recipient, 9_999_999,
                REFERENCE.minusSeconds(60), "PENDING_VERIFICATION");
        nonQualifyingTransfer(sender, recipient, 9_999_999,
                REFERENCE.minusSeconds(120), "PENDING_REVIEW");
        nonQualifyingTransfer(sender, recipient, 9_999_999,
                REFERENCE.minusSeconds(180), "REJECTED");
        nonQualifyingTransfer(sender, recipient, 9_999_999,
                REFERENCE.minusSeconds(240), "BLOCKED");
        completedWalletTransfer(sender, recipient, 9_999_999,
                REFERENCE.plusSeconds(600), "COMPLETED");

        var history = repository.historicalOutgoing(
                sender, REFERENCE, Duration.ofDays(30), current);

        assertEquals(6L, history.count());
        assertEquals(0, new BigDecimal("10000").compareTo(history.averageAmountMinor()));
    }

    @Test
    void b5B6VelocityWindowsCountOnlyPriorQualifyingTransfers() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 50_000_000);

        completedWalletTransfer(sender, recipient, 1_000, REFERENCE.minusSeconds(60), "COMPLETED");
        completedWalletTransfer(sender, recipient, 2_000, REFERENCE.minusSeconds(120), "COMPLETED");
        completedWalletTransfer(sender, recipient, 3_000, REFERENCE.minusSeconds(600), "COMPLETED");
        completedWalletTransfer(sender, recipient, 4_000, REFERENCE.minusSeconds(1_200), "REVERSED");
        completedWalletTransfer(sender, recipient, 5_000, REFERENCE.minusSeconds(7_200), "COMPLETED");
        nonQualifyingTransfer(sender, recipient, 99_000, REFERENCE.minusSeconds(30), "PENDING_REVIEW");
        nonQualifyingTransfer(sender, recipient, 99_000, REFERENCE.minusSeconds(90), "REJECTED");
        completedWalletTransfer(sender, recipient, 99_000, REFERENCE.plusSeconds(30), "COMPLETED");

        UUID current = nonQualifyingTransfer(sender, recipient, 500, REFERENCE, "REQUESTED");

        var fiveMinutes = repository.outgoingInWindow(
                sender, REFERENCE.minus(Duration.ofMinutes(5)), REFERENCE, current);
        assertEquals(2L, fiveMinutes.count());
        assertEquals(3_000L, fiveMinutes.totalAmountMinor());

        var oneHour = repository.outgoingInWindow(
                sender, REFERENCE.minus(Duration.ofMinutes(60)), REFERENCE, current);
        assertEquals(4L, oneHour.count());
        assertEquals(10_000L, oneHour.totalAmountMinor());

        assertEquals(4L, repository.recipientInboundInWindow(
                recipient, REFERENCE.minus(Duration.ofMinutes(60)), REFERENCE, current));
    }

    @Test
    void recipientHistoryAndNearThresholdBandRespectWindowAndStatuses() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        UUID other = customerAccount(user("ACTIVE"), currency);
        credit(system, sender, 100_000_000);

        completedWalletTransfer(sender, recipient, 4_600_000,
                REFERENCE.minusSeconds(1_800), "COMPLETED");
        completedWalletTransfer(sender, recipient, 4_700_000,
                REFERENCE.minusSeconds(1_200), "REVERSED");
        completedWalletTransfer(sender, other, 5_000_000,
                REFERENCE.minusSeconds(600), "COMPLETED");
        completedWalletTransfer(sender, other, 4_800_000,
                REFERENCE.minusSeconds(7_200), "COMPLETED");
        nonQualifyingTransfer(sender, other, 4_900_000,
                REFERENCE.minusSeconds(300), "PENDING_VERIFICATION");

        UUID current = nonQualifyingTransfer(sender, recipient, 4_800_000, REFERENCE, "REQUESTED");

        assertTrue(repository.previousTransferToRecipient(sender, recipient, REFERENCE, current));
        assertFalse(repository.previousTransferToRecipient(sender, other, REFERENCE.minusSeconds(7_300), current));

        long nearThresholdPrior = repository.nearThresholdOutgoingCount(
                sender,
                REFERENCE.minus(Duration.ofMinutes(60)),
                REFERENCE,
                4_500_000,
                5_000_000,
                current
        );
        assertEquals(2L, nearThresholdPrior);
    }
}

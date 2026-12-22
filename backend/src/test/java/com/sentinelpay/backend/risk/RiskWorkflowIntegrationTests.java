package com.sentinelpay.backend.risk;

import com.sentinelpay.backend.account.repository.AccountBalanceRepository;
import com.sentinelpay.backend.risk.service.RiskAssessmentService;
import com.sentinelpay.backend.transfer.dto.TransferResponse;
import com.sentinelpay.backend.transfer.entity.Transfer;
import com.sentinelpay.backend.transfer.enums.TransferStatus;
import com.sentinelpay.backend.transfer.repository.TransferRepository;
import com.sentinelpay.backend.transfer.service.TransferService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** End-to-end scenarios 1–7, decisions I–L, persistence H1–H4 and security P4–P5. */
class RiskWorkflowIntegrationTests extends RiskIntegrationTestSupport {

    @Autowired private ObjectMapper objectMapper;
    @Autowired private RiskAssessmentService riskAssessmentService;
    @Autowired private TransferRepository transferRepository;

    @Test
    void scenario1AllowCompletesWithBalancedLedgerAssessmentAndNoHoldOrCase() throws Exception {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 10_000_000);
        completedWalletTransfer(sender, recipient, 1_000,
                Instant.now().minusSeconds(900), "COMPLETED");
        thresholdFor(currency, 1_000_000);

        TransferService.TransferCommandResult result = transferService.createWalletTransfer(
                actor, request(sender, recipient, 1_000), "allow-" + UUID.randomUUID());
        TransferResponse response = result.response();

        assertEquals(HttpStatus.CREATED, result.httpStatus());
        assertEquals(TransferStatus.COMPLETED, response.status());
        assertNotNull(response.completedAt());
        assertAssessment(response.id(), "0.0000", "ALLOW", List.of());
        assertEquals(1, count("SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?", response.id()));
        assertEquals(1, count("SELECT count(*) FROM ledger_transactions "
                + "WHERE transfer_id = ? AND posting_type = 'ORIGINAL'", response.id()));
        assertLedgerEntries(response.id(), sender, recipient, 1_000);
        assertNoHoldOrCase(response.id());
        assertEquals(0, count("SELECT count(*) FROM account_holds WHERE transfer_id = ?", response.id()));
        assertEquals(9_998_000L, posted(sender));
        assertEquals(2_000L, posted(recipient));
        assertFalse(auditDetailsFor(response.id()).isEmpty());
        assertTrue(auditDetailsFor(response.id()).get(0).contains("decision=ALLOW"));

        String serialized = objectMapper.writeValueAsString(response);
        assertFalse(serialized.contains("score"));
        assertFalse(serialized.contains("factor"));
        assertFalse(serialized.contains("explanation"));
        assertFalse(serialized.contains("importance"));
    }

    @Test
    void scenario2UnusualAmountTriggersAmountAboveHistoryAndStepUp() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 10_000_000);
        for (int i = 0; i < 5; i++) {
            completedWalletTransfer(sender, recipient, 10_000,
                    Instant.now().minusSeconds(3600 + i * 60), "COMPLETED");
        }

        TransferService.TransferCommandResult result = transferService.createWalletTransfer(
                actor, request(sender, recipient, 100_000), "history-" + UUID.randomUUID());
        TransferResponse response = result.response();

        assertEquals(HttpStatus.ACCEPTED, result.httpStatus());
        assertEquals(TransferStatus.PENDING_VERIFICATION, response.status());
        assertNull(response.completedAt());
        assertAssessment(response.id(), "0.2500", "STEP_UP", List.of("AMOUNT_ABOVE_HISTORY"));
        assertEquals(1, count("SELECT count(*) FROM account_holds "
                + "WHERE transfer_id = ? AND status = 'ACTIVE' AND closed_at IS NULL", response.id()));
        assertEquals(0, count("SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?", response.id()));
        assertEquals(0, count("SELECT count(*) FROM cases WHERE transfer_id = ?", response.id()));
        assertEquals(9_950_000L, posted(sender));
        assertEquals(9_850_000L, available(sender));
        assertTrue(auditDetailsFor(response.id()).get(0).contains("AMOUNT_ABOVE_HISTORY"));
    }

    @Test
    void scenario3NewRecipientLargeAmountTriggersStepUp() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 10_000_000);
        thresholdFor(currency, 1_000_000);

        TransferService.TransferCommandResult result = transferService.createWalletTransfer(
                actor, request(sender, recipient, 1_000_000), "new-recipient-" + UUID.randomUUID());
        TransferResponse response = result.response();

        assertEquals(HttpStatus.ACCEPTED, result.httpStatus());
        assertEquals(TransferStatus.PENDING_VERIFICATION, response.status());
        assertAssessment(response.id(), "0.3000", "STEP_UP", List.of("NEW_RECIPIENT_LARGE_AMOUNT"));
        assertEquals(1, count("SELECT count(*) FROM account_holds "
                + "WHERE transfer_id = ? AND status = 'ACTIVE'", response.id()));
        assertEquals(0, count("SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?", response.id()));
        assertEquals(10_000_000L, posted(sender));
        assertEquals(9_000_000L, available(sender));
    }

    @Test
    void scenario4RapidRepeatedTransfersTriggerVelocity() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 10_000_000);
        for (int i = 0; i < 3; i++) {
            completedWalletTransfer(sender, recipient, 1_000,
                    Instant.now().minusSeconds(30 + i * 10), "COMPLETED");
        }

        TransferService.TransferCommandResult result = transferService.createWalletTransfer(
                actor, request(sender, recipient, 1_000), "velocity-" + UUID.randomUUID());
        TransferResponse response = result.response();

        assertEquals(TransferStatus.PENDING_VERIFICATION, response.status());
        assertAssessment(response.id(), "0.3000", "STEP_UP", List.of("HIGH_TRANSFER_VELOCITY"));
        assertEquals(0, count("SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?", response.id()));
    }

    @Test
    void scenario5RapidDrainUsesPreTransferAvailableBalance() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 100_000);

        TransferService.TransferCommandResult result = transferService.createWalletTransfer(
                actor, request(sender, recipient, 85_000), "drain-" + UUID.randomUUID());
        TransferResponse response = result.response();

        assertEquals(TransferStatus.PENDING_VERIFICATION, response.status());
        assertAssessment(response.id(), "0.2500", "STEP_UP", List.of("RAPID_ACCOUNT_DRAIN"));
        assertEquals(100_000L, posted(sender));
        assertEquals(15_000L, available(sender));
        assertEquals(0, count("SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?", response.id()));
    }

    @Test
    void scenario6StructuringDetectsRepeatedNearThresholdTransfers() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 100_000_000);
        thresholdFor(currency, 5_000_000);
        riskProperties.getVelocity().setTotalAmountWindow2Minor(100_000_000L);
        completedWalletTransfer(sender, recipient, 4_600_000,
                Instant.now().minusSeconds(1_800), "COMPLETED");
        completedWalletTransfer(sender, recipient, 4_700_000,
                Instant.now().minusSeconds(1_200), "REVERSED");

        TransferService.TransferCommandResult result = transferService.createWalletTransfer(
                actor, request(sender, recipient, 4_800_000), "structuring-" + UUID.randomUUID());
        TransferResponse response = result.response();

        assertEquals(TransferStatus.PENDING_VERIFICATION, response.status());
        assertAssessment(response.id(), "0.3500", "STEP_UP",
                List.of("REPEATED_NEAR_THRESHOLD_TRANSFERS"));
        assertTrue(jdbc.queryForObject("""
                SELECT explanation FROM risk_factors f
                JOIN risk_assessments a ON a.id = f.risk_assessment_id
                WHERE a.transfer_id = ?
                """, String.class, response.id()).contains("below the configured transaction threshold"));
    }

    @Test
    void scenario7HoldCreatesPendingReviewActiveHoldAndOpenCaseWithNoLedger() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 10_000_000);
        thresholdFor(currency, 1_000_000);
        riskProperties.getVelocity().setMaxTransfersWindow1(0);

        TransferService.TransferCommandResult result = transferService.createWalletTransfer(
                actor, request(sender, recipient, 1_000_000), "hold-" + UUID.randomUUID());
        TransferResponse response = result.response();

        assertEquals(HttpStatus.ACCEPTED, result.httpStatus());
        assertEquals(TransferStatus.PENDING_REVIEW, response.status());
        assertNull(response.completedAt());
        assertAssessment(response.id(), "0.6000", "HOLD",
                List.of("HIGH_TRANSFER_VELOCITY", "NEW_RECIPIENT_LARGE_AMOUNT"));
        // H2: deterministic order by descending importance then factor code,
        // with exact rule weights, RULE factor type and non-empty explanations.
        List<String> explanations = jdbc.queryForList("""
                SELECT f.explanation FROM risk_factors f
                JOIN risk_assessments a ON a.id = f.risk_assessment_id
                WHERE a.transfer_id = ? ORDER BY f.factor_rank ASC
                """, String.class, response.id());
        assertEquals(2, explanations.size());
        assertTrue(explanations.get(0).contains("configured transfer frequency"));
        assertTrue(explanations.get(1).contains("without previous successful transfer history"));
        List<BigDecimal> importances = jdbc.queryForList("""
                SELECT f.importance FROM risk_factors f
                JOIN risk_assessments a ON a.id = f.risk_assessment_id
                WHERE a.transfer_id = ? ORDER BY f.factor_rank ASC
                """, BigDecimal.class, response.id());
        assertEquals(new BigDecimal("0.300000"), importances.get(0));
        assertEquals(new BigDecimal("0.300000"), importances.get(1));
        assertEquals("RULE", jdbc.queryForObject("""
                SELECT min(f.factor_type) FROM risk_factors f
                JOIN risk_assessments a ON a.id = f.risk_assessment_id
                WHERE a.transfer_id = ?
                """, String.class, response.id()));
        assertEquals(1, count("SELECT count(*) FROM account_holds "
                + "WHERE transfer_id = ? AND status = 'ACTIVE' AND closed_at IS NULL", response.id()));
        assertEquals(1, count("SELECT count(*) FROM cases WHERE transfer_id = ? "
                + "AND status = 'OPEN' AND assigned_user_id IS NULL "
                + "AND resolution_note IS NULL AND resolved_at IS NULL", response.id()));
        assertEquals(0, count("SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?", response.id()));
        assertEquals(0, count("SELECT count(*) FROM ledger_entries e JOIN ledger_transactions lt "
                + "ON lt.id = e.ledger_transaction_id WHERE lt.transfer_id = ?", response.id()));
        assertEquals(10_000_000L, posted(sender));
        assertEquals(9_000_000L, available(sender));
        assertTrue(auditDetailsFor(response.id()).get(0).contains("decision=HOLD"));
    }

    @Test
    void blockCreatesBlockedTransferWithoutHoldCaseOrLedger() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 2_000_000);
        thresholdFor(currency, 1_000_000);
        riskProperties.getVelocity().setMaxTransfersWindow1(0);
        riskProperties.getRapidDrain().setRatio(new BigDecimal("0.01"));

        TransferService.TransferCommandResult result = transferService.createWalletTransfer(
                actor, request(sender, recipient, 1_000_000), "block-" + UUID.randomUUID());
        TransferResponse response = result.response();

        assertEquals(HttpStatus.UNPROCESSABLE_CONTENT, result.httpStatus());
        assertEquals(TransferStatus.BLOCKED, response.status());
        assertAssessment(response.id(), "0.8500", "BLOCK",
                List.of("HIGH_TRANSFER_VELOCITY", "NEW_RECIPIENT_LARGE_AMOUNT", "RAPID_ACCOUNT_DRAIN"));
        assertNoHoldOrCase(response.id());
        assertEquals(0, count("SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?", response.id()));
        assertEquals(2_000_000L, posted(sender));
        assertEquals(2_000_000L, available(sender));
        String body = objectMapper.writeValueAsString(response);
        assertFalse(body.contains("score"));
        assertFalse(body.contains("factor"));
        assertFalse(body.contains("explanation"));
    }

    @Test
    void p4UnknownCurrencyDoesNotInheritLkrThreshold() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 100_000_000);

        assertNull(riskProperties.getNewRecipient().thresholdFor(currency));
        TransferService.TransferCommandResult result = transferService.createWalletTransfer(
                actor, request(sender, recipient, 5_000_000), "currency-" + UUID.randomUUID());
        TransferResponse response = result.response();

        assertEquals(HttpStatus.CREATED, result.httpStatus());
        assertAssessment(response.id(), "0.0000", "ALLOW", List.of());
    }

    @Test
    void h3ReassessmentAppendsHistoryWithoutOverwritingPriorAssessment() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 10_000_000);

        TransferService.TransferCommandResult result = transferService.createWalletTransfer(
                actor, request(sender, recipient, 1_000), "reassess-" + UUID.randomUUID());
        UUID transferId = result.response().id();
        UUID firstId = jdbc.queryForObject(
                "SELECT id FROM risk_assessments WHERE transfer_id = ?", UUID.class, transferId);
        String firstScore = jdbc.queryForObject(
                "SELECT score::text FROM risk_assessments WHERE id = ?", String.class, firstId);
        String firstDecision = jdbc.queryForObject(
                "SELECT decision FROM risk_assessments WHERE id = ?", String.class, firstId);
        String firstTimestamp = jdbc.queryForObject(
                "SELECT assessed_at::text FROM risk_assessments WHERE id = ?", String.class, firstId);

        transactions.executeWithoutResult(tx -> {
            Transfer stored = transferRepository.findById(transferId).orElseThrow();
            riskAssessmentService.assess(
                    stored, currency, available(sender), actor, transferId);
        });

        assertEquals(2, count("SELECT count(*) FROM risk_assessments WHERE transfer_id = ?", transferId));
        assertEquals(firstId, jdbc.queryForObject(
                "SELECT id FROM risk_assessments WHERE transfer_id = ? "
                        + "ORDER BY assessed_at ASC LIMIT 1", UUID.class, transferId));
        // H4: the earlier assessment remains intact and append-only.
        assertEquals(firstScore, jdbc.queryForObject(
                "SELECT score::text FROM risk_assessments WHERE id = ?", String.class, firstId));
        assertEquals(firstDecision, jdbc.queryForObject(
                "SELECT decision FROM risk_assessments WHERE id = ?", String.class, firstId));
        assertEquals(firstTimestamp, jdbc.queryForObject(
                "SELECT assessed_at::text FROM risk_assessments WHERE id = ?", String.class, firstId));
        assertEquals("RULES_ONLY", jdbc.queryForObject(
                "SELECT scoring_source FROM risk_assessments WHERE id = ?", String.class, firstId));
        assertNull(jdbc.queryForObject(
                "SELECT model_version FROM risk_assessments WHERE id = ?", String.class, firstId));
        assertEquals(0, count("SELECT count(*) FROM risk_factors WHERE risk_assessment_id = ?", firstId));
    }

    private void assertAssessment(
            UUID transferId,
            String score,
            String decision,
            List<String> expectedFactors
    ) {
        assertEquals(1, count("SELECT count(*) FROM risk_assessments WHERE transfer_id = ?", transferId));
        assertEquals(new BigDecimal(score), jdbc.queryForObject(
                "SELECT score FROM risk_assessments WHERE transfer_id = ?", BigDecimal.class, transferId));
        assertEquals("RULES_ONLY", jdbc.queryForObject(
                "SELECT scoring_source FROM risk_assessments WHERE transfer_id = ?", String.class, transferId));
        assertNull(jdbc.queryForObject(
                "SELECT model_version FROM risk_assessments WHERE transfer_id = ?", String.class, transferId));
        assertEquals(decision, jdbc.queryForObject(
                "SELECT decision FROM risk_assessments WHERE transfer_id = ?", String.class, transferId));
        assertEquals(expectedFactors, factorCodes(transferId));
        List<Integer> ranks = jdbc.queryForList("""
                SELECT f.factor_rank FROM risk_factors f
                JOIN risk_assessments a ON a.id = f.risk_assessment_id
                WHERE a.transfer_id = ? ORDER BY f.factor_rank ASC
                """, Integer.class, transferId);
        assertEquals(expectedFactors.size(), ranks.size());
        for (int i = 0; i < ranks.size(); i++) {
            assertEquals(i + 1, ranks.get(i));
        }
    }

    private void assertLedgerEntries(UUID transferId, UUID sender, UUID recipient, long amount) {
        assertEquals(2, count("SELECT count(*) FROM ledger_entries e "
                + "JOIN ledger_transactions lt ON lt.id = e.ledger_transaction_id "
                + "WHERE lt.transfer_id = ?", transferId));
        assertEquals(0L, jdbc.queryForObject("""
                SELECT coalesce(sum(e.amount_delta_minor), 0)
                FROM ledger_entries e
                JOIN ledger_transactions lt ON lt.id = e.ledger_transaction_id
                WHERE lt.transfer_id = ?
                """, Long.class, transferId));
        assertEquals(-amount, jdbc.queryForObject("""
                SELECT e.amount_delta_minor FROM ledger_entries e
                JOIN ledger_transactions lt ON lt.id = e.ledger_transaction_id
                WHERE lt.transfer_id = ? AND e.account_id = ?
                """, Long.class, transferId, sender));
        assertEquals(amount, jdbc.queryForObject("""
                SELECT e.amount_delta_minor FROM ledger_entries e
                JOIN ledger_transactions lt ON lt.id = e.ledger_transaction_id
                WHERE lt.transfer_id = ? AND e.account_id = ?
                """, Long.class, transferId, recipient));
    }

    private void assertNoHoldOrCase(UUID transferId) {
        assertEquals(0, count("SELECT count(*) FROM account_holds WHERE transfer_id = ?", transferId));
        assertEquals(0, count("SELECT count(*) FROM cases WHERE transfer_id = ?", transferId));
    }
}

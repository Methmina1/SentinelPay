package com.sentinelpay.backend.review;

import com.sentinelpay.backend.transfer.dto.TransferRequest;
import com.sentinelpay.backend.transfer.dto.TransferResponse;
import com.sentinelpay.backend.transfer.enums.TransferStatus;
import com.sentinelpay.backend.transfer.service.TransferService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** C, D, E: approve, reject, duplicate/opposing decisions, assignment and risk-to-review integration. */
class ReviewDecisionIntegrationTests extends ReviewIntegrationTestSupport {

    @Test
    void approveCompletesTransferCapturesHoldCreatesOneBalancedPostingAndAudit() throws Exception {
        ReviewFixture fixture = reviewFixture();
        UUID analyst = fixture.analystId();
        Csrf csrf = csrf();

        JsonNode body = json(postAs(analyst, csrf,
                "/api/reviews/" + fixture.caseId() + "/approve",
                noteJson("Approved after manual verification"))
                .andExpect(status().isOk()));

        assertEquals("APPROVED", body.get("caseStatus").asText());
        assertEquals("COMPLETED", body.get("transferStatus").asText());
        assertEquals("CAPTURED", body.get("holdStatus").asText());
        assertEquals(analyst.toString(), body.get("assignedUserId").asText());
        assertEquals("Approved after manual verification", body.get("resolutionNote").asText());
        assertFalse(body.get("resolvedAt").isNull());
        assertFalse(body.get("holdClosedAt").isNull());
        assertFalse(body.get("transferCompletedAt").isNull());

        assertEquals(1, count("SELECT count(*) FROM cases WHERE id = ? AND status = 'APPROVED' "
                + "AND assigned_user_id = ? AND resolution_note = ? AND resolved_at IS NOT NULL",
                fixture.caseId(), analyst, "Approved after manual verification"));
        assertEquals(1, count("SELECT count(*) FROM transfers WHERE id = ? "
                + "AND status = 'COMPLETED' AND completed_at IS NOT NULL", fixture.transferId()));
        assertEquals(1, count("SELECT count(*) FROM account_holds WHERE id = ? "
                + "AND status = 'CAPTURED' AND closed_at IS NOT NULL", fixture.holdId()));

        assertEquals(1, count("SELECT count(*) FROM ledger_transactions "
                + "WHERE transfer_id = ? AND posting_type = 'ORIGINAL'", fixture.transferId()));
        assertEquals(2, count("SELECT count(*) FROM ledger_entries e JOIN ledger_transactions lt "
                + "ON lt.id = e.ledger_transaction_id WHERE lt.transfer_id = ?", fixture.transferId()));
        assertEquals(-fixture.amountMinor(), jdbc.queryForObject("""
                SELECT e.amount_delta_minor FROM ledger_entries e
                JOIN ledger_transactions lt ON lt.id = e.ledger_transaction_id
                WHERE lt.transfer_id = ? AND e.account_id = ?
                """, Long.class, fixture.transferId(), fixture.senderAccountId()));
        assertEquals(fixture.amountMinor(), jdbc.queryForObject("""
                SELECT e.amount_delta_minor FROM ledger_entries e
                JOIN ledger_transactions lt ON lt.id = e.ledger_transaction_id
                WHERE lt.transfer_id = ? AND e.account_id = ?
                """, Long.class, fixture.transferId(), fixture.recipientAccountId()));

        assertEquals(1, caseAuditCount(fixture.caseId(), "CASE_APPROVED"));
        String details = jdbc.queryForObject("""
                SELECT details FROM audit_events WHERE case_id = ? AND event_type = 'CASE_APPROVED'
                """, String.class, fixture.caseId());
        assertTrue(details.contains("transferId=" + fixture.transferId()));
        assertTrue(details.contains("resolutionNote=Approved after manual verification"));
        assertEquals(0, count("SELECT count(*) FROM audit_events WHERE case_id = ? AND transfer_id IS NOT NULL",
                fixture.caseId()));
        assertEquals(analyst.toString(), jdbc.queryForObject("""
                SELECT actor_user_id FROM audit_events WHERE case_id = ? AND event_type = 'CASE_APPROVED'
                """, String.class, fixture.caseId()));
        assertEquals(posted(fixture.senderAccountId()), available(fixture.senderAccountId()));
    }

    @Test
    void rejectReleasesHoldRestoresAvailableBalanceAndCreatesNoLedgerOrEntries() throws Exception {
        ReviewFixture fixture = reviewFixture();
        UUID analyst = fixture.analystId();
        Csrf csrf = csrf();
        assertEquals(9_000_000L, available(fixture.senderAccountId()));

        JsonNode body = json(postAs(analyst, csrf,
                "/api/reviews/" + fixture.caseId() + "/reject",
                noteJson("Rejected after investigation"))
                .andExpect(status().isOk()));

        assertEquals("REJECTED", body.get("caseStatus").asText());
        assertEquals("REJECTED", body.get("transferStatus").asText());
        assertEquals("RELEASED", body.get("holdStatus").asText());
        assertEquals(analyst.toString(), body.get("assignedUserId").asText());
        assertEquals("Rejected after investigation", body.get("resolutionNote").asText());
        assertFalse(body.get("resolvedAt").isNull());
        assertFalse(body.get("holdClosedAt").isNull());

        assertEquals(1, count("SELECT count(*) FROM cases WHERE id = ? AND status = 'REJECTED' "
                + "AND assigned_user_id = ? AND resolution_note = ? AND resolved_at IS NOT NULL",
                fixture.caseId(), analyst, "Rejected after investigation"));
        assertEquals(1, count("SELECT count(*) FROM transfers WHERE id = ? "
                + "AND status = 'REJECTED' AND completed_at IS NULL", fixture.transferId()));
        assertEquals(1, count("SELECT count(*) FROM account_holds WHERE id = ? "
                + "AND status = 'RELEASED' AND closed_at IS NOT NULL", fixture.holdId()));
        assertEquals(0, count("SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?",
                fixture.transferId()));
        assertEquals(0, count("SELECT count(*) FROM ledger_entries e JOIN ledger_transactions lt "
                + "ON lt.id = e.ledger_transaction_id WHERE lt.transfer_id = ?", fixture.transferId()));
        assertEquals(10_000_000L, available(fixture.senderAccountId()));
        assertEquals(10_000_000L, posted(fixture.senderAccountId()));
        assertEquals(1, caseAuditCount(fixture.caseId(), "CASE_REJECTED"));
    }

    @Test
    void duplicateAndOpposingDecisionsReturnConflictWithoutExtraSideEffects() throws Exception {
        ReviewFixture approvedFirst = reviewFixture();
        Csrf csrf = csrf();
        postAs(approvedFirst.analystId(), csrf,
                "/api/reviews/" + approvedFirst.caseId() + "/approve",
                noteJson("First approval")).andExpect(status().isOk());

        postAs(approvedFirst.analystId(), csrf,
                "/api/reviews/" + approvedFirst.caseId() + "/approve",
                noteJson("Second approval")).andExpect(status().isConflict());
        postAs(approvedFirst.analystId(), csrf,
                "/api/reviews/" + approvedFirst.caseId() + "/reject",
                noteJson("Reject after approve")).andExpect(status().isConflict());

        assertEquals(1, count("SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?",
                approvedFirst.transferId()));
        assertEquals(1, caseAuditCount(approvedFirst.caseId(), "CASE_APPROVED"));
        assertEquals(0, caseAuditCount(approvedFirst.caseId(), "CASE_REJECTED"));

        ReviewFixture rejectedFirst = reviewFixture();
        postAs(rejectedFirst.analystId(), csrf,
                "/api/reviews/" + rejectedFirst.caseId() + "/reject",
                noteJson("First rejection")).andExpect(status().isOk());
        postAs(rejectedFirst.analystId(), csrf,
                "/api/reviews/" + rejectedFirst.caseId() + "/reject",
                noteJson("Second rejection")).andExpect(status().isConflict());
        postAs(rejectedFirst.analystId(), csrf,
                "/api/reviews/" + rejectedFirst.caseId() + "/approve",
                noteJson("Approve after reject")).andExpect(status().isConflict());

        assertEquals(0, count("SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?",
                rejectedFirst.transferId()));
        assertEquals(1, caseAuditCount(rejectedFirst.caseId(), "CASE_REJECTED"));
        assertEquals(0, caseAuditCount(rejectedFirst.caseId(), "CASE_APPROVED"));
    }

    @Test
    void analystCanAssignOpenCaseToSelfAndAssignmentIsAudited() throws Exception {
        ReviewFixture fixture = reviewFixture();
        UUID analyst = fixture.analystId();
        UUID otherAnalyst = reviewer("ANALYST", "ACTIVE");
        Csrf csrf = csrf();

        JsonNode first = json(postAs(analyst, csrf,
                "/api/reviews/" + fixture.caseId() + "/assign-to-me", "{}")
                .andExpect(status().isOk()));
        assertEquals(analyst.toString(), first.get("assignedUserId").asText());
        assertEquals("OPEN", first.get("caseStatus").asText());
        assertEquals(1, caseAuditCount(fixture.caseId(), "CASE_ASSIGNED"));

        // Re-assigning to the same analyst does not create a redundant audit event.
        postAs(analyst, csrf, "/api/reviews/" + fixture.caseId() + "/assign-to-me", "{}")
                .andExpect(status().isOk());
        assertEquals(1, caseAuditCount(fixture.caseId(), "CASE_ASSIGNED"));

        JsonNode second = json(postAs(otherAnalyst, csrf,
                "/api/reviews/" + fixture.caseId() + "/assign-to-me", "{}")
                .andExpect(status().isOk()));
        assertEquals(otherAnalyst.toString(), second.get("assignedUserId").asText());
        assertEquals(2, caseAuditCount(fixture.caseId(), "CASE_ASSIGNED"));
        String details = jdbc.queryForObject("""
                SELECT details FROM audit_events WHERE case_id = ? AND event_type = 'CASE_ASSIGNED'
                ORDER BY created_at DESC LIMIT 1
                """, String.class, fixture.caseId());
        assertTrue(details.contains("previousAssignedUserId=" + analyst));
    }

    @Test
    void closedCaseCannotBeAssigned() throws Exception {
        ReviewFixture fixture = reviewFixture();
        UUID analyst = fixture.analystId();
        closeCaseDirectly(fixture.caseId(), "APPROVED", analyst, "Closed in setup");

        postAs(analyst, csrf(), "/api/reviews/" + fixture.caseId() + "/assign-to-me", "{}")
                .andExpect(status().isConflict());
        assertEquals(0, caseAuditCount(fixture.caseId(), "CASE_ASSIGNED"));
    }

    @Test
    void endToEndRiskHoldCaseCanBeApprovedByAnalyst() throws Exception {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID analyst = reviewer("ANALYST", "ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 10_000_000L);
        thresholdFor(currency, 1_000_000L);
        riskProperties.getVelocity().setMaxTransfersWindow1(0);

        TransferService.TransferCommandResult created = transferService.createWalletTransfer(
                actor, new TransferRequest(sender, recipient, 1_000_000L), "review-e2e-" + UUID.randomUUID());
        assertEquals(HttpStatus.ACCEPTED, created.httpStatus());
        TransferResponse transfer = created.response();
        assertEquals(TransferStatus.PENDING_REVIEW, transfer.status());

        UUID caseId = jdbc.queryForObject(
                "SELECT id FROM cases WHERE transfer_id = ?", UUID.class, transfer.id());
        JsonNode approved = json(postAs(analyst, csrf(),
                "/api/reviews/" + caseId + "/approve",
                noteJson("Risk hold cleared after analyst review"))
                .andExpect(status().isOk()));

        assertEquals("APPROVED", approved.get("caseStatus").asText());
        assertEquals("COMPLETED", approved.get("transferStatus").asText());
        assertEquals("CAPTURED", approved.get("holdStatus").asText());
        assertEquals(1, count("SELECT count(*) FROM ledger_transactions "
                + "WHERE transfer_id = ? AND posting_type = 'ORIGINAL'", transfer.id()));
        assertEquals(2, count("SELECT count(*) FROM ledger_entries e JOIN ledger_transactions lt "
                + "ON lt.id = e.ledger_transaction_id WHERE lt.transfer_id = ?", transfer.id()));
        assertEquals(1, caseAuditCount(caseId, "CASE_APPROVED"));
        assertEquals(9_000_000L, available(sender));
    }
}

package com.sentinelpay.backend.review;

import com.sentinelpay.backend.risk.RiskIntegrationTestSupport;
import org.springframework.beans.factory.annotation.Autowired;
import jakarta.servlet.ServletException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Shared real-PostgreSQL fixtures and HTTP helpers for analyst review tests. */
public abstract class ReviewIntegrationTestSupport extends RiskIntegrationTestSupport {

    @Autowired protected ObjectMapper mapper;

    protected record ReviewFixture(
            UUID caseId,
            UUID transferId,
            UUID holdId,
            UUID analystId,
            UUID customerId,
            UUID senderAccountId,
            UUID recipientAccountId,
            String currency,
            long amountMinor,
            UUID riskAssessmentId
    ) {
    }

    protected UUID reviewer(String role, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users(id, email, password_hash, role, status)
                VALUES (?, ?, 'test-hash', ?, ?)
                """, id, "review-" + id + "@example.com", role, status);
        return id;
    }

    /** Creates an OPEN case, PENDING_REVIEW transfer, ACTIVE hold and real risk assessment. */
    protected ReviewFixture reviewFixture() {
        return reviewFixture(1_000_000L, Instant.now());
    }

    protected ReviewFixture reviewFixture(long amountMinor, Instant caseCreatedAt) {
        return reviewFixture(amountMinor, caseCreatedAt, false);
    }

    /** When directCredit is true, fixture setup bypasses LedgerService (for mocked-ledger tests). */
    protected ReviewFixture reviewFixture(long amountMinor, Instant caseCreatedAt, boolean directCredit) {
        String currency = uniqueCurrency();
        UUID analyst = reviewer("ANALYST", "ACTIVE");
        UUID customer = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(customer, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        if (directCredit) {
            creditDirect(system, sender, 10_000_000L);
        } else {
            credit(system, sender, 10_000_000L);
        }

        UUID transferId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO transfers
                    (id, sender_account_id, recipient_account_id, amount_minor,
                     transfer_kind, status, created_at, completed_at)
                VALUES (?, ?, ?, ?, 'WALLET_TRANSFER', 'REQUESTED', ?, NULL)
                """, transferId, sender, recipient, amountMinor,
                Timestamp.from(caseCreatedAt.minusSeconds(2)));
        jdbc.update("UPDATE transfers SET status = 'PENDING_REVIEW' WHERE id = ?", transferId);

        UUID holdId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO account_holds(id, transfer_id, status, created_at, closed_at)
                VALUES (?, ?, 'ACTIVE', ?, NULL)
                """, holdId, transferId, Timestamp.from(caseCreatedAt.minusSeconds(1)));

        UUID caseId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO cases(id, transfer_id, assigned_user_id, status,
                    resolution_note, created_at, resolved_at)
                VALUES (?, ?, NULL, 'OPEN', NULL, ?, NULL)
                """, caseId, transferId, Timestamp.from(caseCreatedAt));

        UUID assessmentId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO risk_assessments
                    (id, transfer_id, score, scoring_source, model_version, decision, assessed_at)
                VALUES (?, ?, 0.6000, 'RULES_ONLY', NULL, 'HOLD', ?)
                """, assessmentId, transferId, Timestamp.from(caseCreatedAt.minusSeconds(2)));
        jdbc.update("""
                INSERT INTO risk_factors
                    (id, risk_assessment_id, factor_rank, factor_type,
                     factor_code, explanation, importance)
                VALUES (?, ?, 1, 'RULE', 'HIGH_TRANSFER_VELOCITY',
                    'Sender exceeded configured transfer frequency.', 0.300000)
                """, UUID.randomUUID(), assessmentId);
        jdbc.update("""
                INSERT INTO risk_factors
                    (id, risk_assessment_id, factor_rank, factor_type,
                     factor_code, explanation, importance)
                VALUES (?, ?, 2, 'RULE', 'NEW_RECIPIENT_LARGE_AMOUNT',
                    'Large first transfer to a new recipient.', 0.300000)
                """, UUID.randomUUID(), assessmentId);

        return new ReviewFixture(caseId, transferId, holdId, analyst, customer,
                sender, recipient, currency, amountMinor, assessmentId);
    }

    /** Credits via JDBC so a mocked LedgerService does not interfere with fixture setup. */
    protected void creditDirect(UUID systemAccount, UUID account, long amountMinor) {
        UUID deposit = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO transfers
                    (id, sender_account_id, recipient_account_id, amount_minor, transfer_kind)
                VALUES (?, ?, ?, ?, 'SIMULATED_DEPOSIT')
                """, deposit, systemAccount, account, amountMinor);

        transactions.executeWithoutResult(status -> {
            jdbc.update("UPDATE transfers SET status = 'COMPLETED', completed_at = now() WHERE id = ?",
                    deposit);
            UUID group = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO ledger_transactions(id, transfer_id, posting_type)
                    VALUES (?, ?, 'ORIGINAL')
                    """, group, deposit);
            jdbc.update("""
                    INSERT INTO ledger_entries
                        (ledger_transaction_id, account_id, amount_delta_minor)
                    VALUES (?, ?, ?), (?, ?, ?)
                    """, group, systemAccount, -amountMinor, group, account, amountMinor);
        });
    }

    protected void closeCaseDirectly(UUID caseId, String status, UUID analystId, String note) {
        jdbc.update("""
                UPDATE cases SET status = ?, assigned_user_id = ?,
                    resolution_note = ?, resolved_at = now() WHERE id = ?
                """, status, analystId, note, caseId);
    }

    protected ResultActions getAs(UUID actor, String path) throws Exception {
        return mvc.perform(get(path).header("Authorization", bearer(actor)));
    }

    protected ResultActions postAs(UUID actor, Csrf csrf, String path, String json) throws Exception {
        return mvc.perform(post(path)
                .header("Authorization", bearer(actor))
                .cookie(csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    /** Asserts that an injected failure aborts the request (MockMvc rethrows uncaught 500s). */
    protected void postExpectingFailure(UUID actor, Csrf csrf, String path, String json, String expectedMessage) {
        ServletException failure = org.junit.jupiter.api.Assertions.assertThrows(
                ServletException.class, () -> postAs(actor, csrf, path, json));
        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        org.junit.jupiter.api.Assertions.assertTrue(
                cause.getMessage() != null && cause.getMessage().contains(expectedMessage),
                "Expected failure containing '" + expectedMessage + "' but got: " + cause);
    }

    protected JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    protected static String noteJson(String note) {
        return "{\"resolutionNote\":\"" + note + "\"}";
    }

    protected int caseAuditCount(UUID caseId, String eventType) {
        return count("SELECT count(*) FROM audit_events WHERE case_id = ? AND event_type = ?",
                caseId, eventType);
    }
}

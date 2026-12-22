package com.sentinelpay.backend.risk;

import com.sentinelpay.backend.risk.entity.AccountHold;
import com.sentinelpay.backend.risk.entity.ReviewCase;
import com.sentinelpay.backend.risk.repository.AccountHoldRepository;
import com.sentinelpay.backend.risk.repository.RiskFeatureRepository;
import com.sentinelpay.backend.risk.repository.ReviewCaseRepository;
import com.sentinelpay.backend.transfer.dto.TransferRequest;
import com.sentinelpay.backend.transfer.enums.TransferStatus;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

/** Fail-closed rollback verification O1, O2, O4 and O5 against real PostgreSQL. */
class RiskRollbackFailureIntegrationTests extends RiskIntegrationTestSupport {

    @MockitoSpyBean private RiskFeatureRepository featureRepository;
    @MockitoSpyBean private NamedParameterJdbcTemplate namedJdbc;
    @MockitoSpyBean private AccountHoldRepository accountHoldRepository;
    @MockitoSpyBean private ReviewCaseRepository reviewCaseRepository;

    @Test
    void o1RiskFeatureFailureRollsBackEverythingAndDoesNotFallBackToAllow() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 100_000);
        String key = "risk-down-" + UUID.randomUUID();
        TransferRequest req = request(sender, recipient, 1_000);

        doThrow(new IllegalStateException("risk engine unavailable"))
                .when(featureRepository)
                .historicalOutgoing(any(), any(), any(), any());

        assertThrows(DataAccessException.class,
                () -> transferService.createWalletTransfer(actor, req, key));

        assertNothingCommitted(sender, actor, key, 100_000L);

        // After the transient risk outage, the same key succeeds normally.
        doCallRealMethod().when(featureRepository)
                .historicalOutgoing(any(), any(), any(), any());
        var recovered = transferService.createWalletTransfer(actor, req, key);
        assertEquals(HttpStatus.CREATED, recovered.httpStatus());
        assertEquals(TransferStatus.COMPLETED, recovered.response().status());
        assertEquals(1, count("SELECT count(*) FROM risk_assessments WHERE transfer_id = ?",
                recovered.response().id()));
    }

    @Test
    void o2RiskAuditFailureRollsBackAssessmentAndTransfer() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 100_000);
        String key = "audit-down-" + UUID.randomUUID();

        doThrow(new IllegalStateException("audit sink unavailable"))
                .when(namedJdbc)
                .update(anyString(), any(MapSqlParameterSource.class));

        assertThrows(DataAccessException.class,
                () -> transferService.createWalletTransfer(
                        actor, request(sender, recipient, 1_000), key));

        assertNothingCommitted(sender, actor, key, 100_000L);
    }

    @Test
    void o4HoldFailureOnStepUpRollsBackAssessmentAndTransfer() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 2_000);
        riskProperties.getRapidDrain().setRatio(new BigDecimal("0.01"));
        String key = "hold-down-" + UUID.randomUUID();

        doThrow(new IllegalStateException("hold store unavailable"))
                .when(accountHoldRepository)
                .save(any(AccountHold.class));

        assertThrows(IllegalStateException.class,
                () -> transferService.createWalletTransfer(
                        actor, request(sender, recipient, 1_000), key));

        assertNothingCommitted(sender, actor, key, 2_000L);
    }

    @Test
    void o5CaseFailureOnHoldRollsBackAssessmentHoldAndTransfer() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 2_000);
        riskProperties.getVelocity().setMaxTransfersWindow1(0);
        riskProperties.getRapidDrain().setRatio(new BigDecimal("0.01"));
        String key = "case-down-" + UUID.randomUUID();

        doThrow(new IllegalStateException("case store unavailable"))
                .when(reviewCaseRepository)
                .save(any(ReviewCase.class));

        assertThrows(IllegalStateException.class,
                () -> transferService.createWalletTransfer(
                        actor, request(sender, recipient, 1_000), key));

        assertNothingCommitted(sender, actor, key, 2_000L);
    }

    private void assertNothingCommitted(UUID sender, UUID actor, String key, long expectedAvailable) {
        assertEquals(0, count("SELECT count(*) FROM transfers WHERE sender_account_id = ?", sender));
        assertEquals(0, count("""
                SELECT count(*) FROM risk_assessments a
                JOIN transfers t ON t.id = a.transfer_id
                WHERE t.sender_account_id = ?
                """, sender));
        assertEquals(0, count("""
                SELECT count(*) FROM risk_factors f
                JOIN risk_assessments a ON a.id = f.risk_assessment_id
                JOIN transfers t ON t.id = a.transfer_id
                WHERE t.sender_account_id = ?
                """, sender));
        assertEquals(0, count("""
                SELECT count(*) FROM ledger_transactions lt
                JOIN transfers t ON t.id = lt.transfer_id
                WHERE t.sender_account_id = ?
                """, sender));
        assertEquals(0, count("""
                SELECT count(*) FROM account_holds h
                JOIN transfers t ON t.id = h.transfer_id
                WHERE t.sender_account_id = ?
                """, sender));
        assertEquals(0, count("""
                SELECT count(*) FROM cases c
                JOIN transfers t ON t.id = c.transfer_id
                WHERE t.sender_account_id = ?
                """, sender));
        assertEquals(0, count("SELECT count(*) FROM audit_events "
                + "WHERE actor_user_id = ? AND transfer_id IS NOT NULL", actor));
        assertEquals(0, count("SELECT count(*) FROM idempotency_keys WHERE idempotency_key = ?", key));
        assertEquals(expectedAvailable, available(sender));
    }
}

package com.sentinelpay.backend.review;

import com.sentinelpay.backend.risk.repository.AccountHoldRepository;
import com.sentinelpay.backend.risk.repository.ReviewCaseRepository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** H: fail-closed rollback when hold, case or audit writes fail during a decision. */
class ReviewRollbackIntegrationTests extends ReviewIntegrationTestSupport {

    @MockitoSpyBean private AccountHoldRepository accountHoldRepository;
    @MockitoSpyBean private ReviewCaseRepository reviewCaseRepository;
    @MockitoSpyBean private NamedParameterJdbcTemplate namedJdbc;

    @Test
    void holdUpdateFailureDuringApproveRollsBackLedgerTransferCaseAndAudit() throws Exception {
        ReviewFixture fixture = reviewFixture();
        Csrf csrf = csrf();
        doThrow(new IllegalStateException("hold store unavailable"))
                .when(accountHoldRepository).saveAndFlush(any());

        postExpectingFailure(fixture.analystId(), csrf,
                "/api/reviews/" + fixture.caseId() + "/approve",
                noteJson("Approve with hold failure"), "hold store unavailable");

        assertApproveRolledBack(fixture);
    }

    @Test
    void caseUpdateFailureDuringApproveRollsBackLedgerTransferHoldAndAudit() throws Exception {
        ReviewFixture fixture = reviewFixture();
        doThrow(new IllegalStateException("case store unavailable"))
                .when(reviewCaseRepository).saveAndFlush(any());

        postExpectingFailure(fixture.analystId(), csrf(),
                "/api/reviews/" + fixture.caseId() + "/approve",
                noteJson("Approve with case failure"), "case store unavailable");

        assertApproveRolledBack(fixture);
    }

    @Test
    void auditFailureDuringApproveRollsBackEveryChange() throws Exception {
        ReviewFixture fixture = reviewFixture();
        doThrow(new IllegalStateException("audit sink unavailable"))
                .when(namedJdbc).update(anyString(), any(MapSqlParameterSource.class));

        postExpectingFailure(fixture.analystId(), csrf(),
                "/api/reviews/" + fixture.caseId() + "/approve",
                noteJson("Approve with audit failure"), "audit sink unavailable");

        assertApproveRolledBack(fixture);

        // Transient audit outage recovers on the same OPEN case.
        doCallRealMethod().when(namedJdbc).update(anyString(), any(MapSqlParameterSource.class));
        postAs(fixture.analystId(), csrf(),
                "/api/reviews/" + fixture.caseId() + "/approve", noteJson("Approve after recovery"))
                .andExpect(status().isOk());
        assertEquals(1, count("SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?",
                fixture.transferId()));
        assertEquals(1, caseAuditCount(fixture.caseId(), "CASE_APPROVED"));
    }

    @Test
    void auditFailureDuringRejectRollsBackEveryChange() throws Exception {
        ReviewFixture fixture = reviewFixture();
        doThrow(new IllegalStateException("audit sink unavailable"))
                .when(namedJdbc).update(anyString(), any(MapSqlParameterSource.class));

        postExpectingFailure(fixture.analystId(), csrf(),
                "/api/reviews/" + fixture.caseId() + "/reject",
                noteJson("Reject with audit failure"), "audit sink unavailable");

        assertRejectRolledBack(fixture);
    }

    private void assertApproveRolledBack(ReviewFixture fixture) {
        assertStillOpenWithActiveHold(fixture);
        assertEquals(0, count("SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?",
                fixture.transferId()));
        assertEquals(0, count("SELECT count(*) FROM ledger_entries e JOIN ledger_transactions lt "
                + "ON lt.id = e.ledger_transaction_id WHERE lt.transfer_id = ?", fixture.transferId()));
    }

    private void assertRejectRolledBack(ReviewFixture fixture) {
        assertStillOpenWithActiveHold(fixture);
        assertEquals(0, count("SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?",
                fixture.transferId()));
    }

    private void assertStillOpenWithActiveHold(ReviewFixture fixture) {
        assertEquals(1, count("SELECT count(*) FROM cases WHERE id = ? AND status = 'OPEN' "
                + "AND assigned_user_id IS NULL AND resolution_note IS NULL AND resolved_at IS NULL",
                fixture.caseId()));
        assertEquals(1, count("SELECT count(*) FROM transfers WHERE id = ? AND status = 'PENDING_REVIEW' "
                + "AND completed_at IS NULL", fixture.transferId()));
        assertEquals(1, count("SELECT count(*) FROM account_holds WHERE id = ? AND status = 'ACTIVE' "
                + "AND closed_at IS NULL", fixture.holdId()));
        assertEquals(0, count("SELECT count(*) FROM audit_events WHERE case_id = ?", fixture.caseId()));
        assertEquals(9_000_000L, available(fixture.senderAccountId()));
        assertEquals(10_000_000L, posted(fixture.senderAccountId()));
    }
}

package com.sentinelpay.backend.review;

import com.sentinelpay.backend.ledger.services.LedgerService;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;

/** H: ledger posting failure during approval must roll back all review state. */
class ReviewLedgerFailureRollbackIntegrationTests extends ReviewIntegrationTestSupport {

    @MockitoBean private LedgerService ledgerService;

    @Test
    void ledgerFailureDuringApproveLeavesCaseOpenTransferPendingHoldActiveAndNoEntries() throws Exception {
        ReviewFixture fixture = reviewFixture(1_000_000L, Instant.now(), true);
        doThrow(new IllegalStateException("ledger unavailable"))
                .when(ledgerService).postOriginalTransfer(any(), any(), any(), anyLong());

        postExpectingFailure(fixture.analystId(), csrf(),
                "/api/reviews/" + fixture.caseId() + "/approve",
                noteJson("Approve with ledger failure"), "ledger unavailable");

        assertEquals(1, count("SELECT count(*) FROM cases WHERE id = ? AND status = 'OPEN' "
                + "AND assigned_user_id IS NULL AND resolution_note IS NULL AND resolved_at IS NULL",
                fixture.caseId()));
        assertEquals(1, count("SELECT count(*) FROM transfers WHERE id = ? "
                + "AND status = 'PENDING_REVIEW' AND completed_at IS NULL", fixture.transferId()));
        assertEquals(1, count("SELECT count(*) FROM account_holds WHERE id = ? "
                + "AND status = 'ACTIVE' AND closed_at IS NULL", fixture.holdId()));
        assertEquals(0, count("SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?",
                fixture.transferId()));
        assertEquals(0, count("SELECT count(*) FROM ledger_entries e JOIN ledger_transactions lt "
                + "ON lt.id = e.ledger_transaction_id WHERE lt.transfer_id = ?", fixture.transferId()));
        assertEquals(0, caseAuditCount(fixture.caseId(), "CASE_APPROVED"));
        assertEquals(9_000_000L, available(fixture.senderAccountId()));
        assertEquals(10_000_000L, posted(fixture.senderAccountId()));
    }
}

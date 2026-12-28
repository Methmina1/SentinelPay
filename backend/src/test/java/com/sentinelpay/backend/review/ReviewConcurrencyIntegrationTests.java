package com.sentinelpay.backend.review;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** G: concurrent analysts resolving the same case. */
class ReviewConcurrencyIntegrationTests extends ReviewIntegrationTestSupport {

    @Test
    void twoConcurrentApprovalsProduceOneDecisionAndOneLedgerPosting() throws Exception {
        ReviewFixture fixture = reviewFixture();
        UUID secondAnalyst = reviewer("ANALYST", "ACTIVE");
        Csrf csrf = csrf();

        List<Integer> statuses = race(
                () -> postAs(fixture.analystId(), csrf,
                        "/api/reviews/" + fixture.caseId() + "/approve", noteJson("Approval A")),
                () -> postAs(secondAnalyst, csrf,
                        "/api/reviews/" + fixture.caseId() + "/approve", noteJson("Approval B"))
        );

        assertEquals(1, statuses.stream().filter(s -> s == 200).count(), "Exactly one approval must succeed");
        assertEquals(1, statuses.stream().filter(s -> s == 409).count(), "The other must receive a conflict");
        assertEquals("APPROVED", statusOf(fixture.caseId()));
        assertEquals(1, count("SELECT count(*) FROM transfers WHERE id = ? AND status = 'COMPLETED'",
                fixture.transferId()));
        assertEquals(1, count("SELECT count(*) FROM account_holds WHERE id = ? AND status = 'CAPTURED'",
                fixture.holdId()));
        assertEquals(1, count("SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?",
                fixture.transferId()));
        assertEquals(2, count("SELECT count(*) FROM ledger_entries e JOIN ledger_transactions lt "
                + "ON lt.id = e.ledger_transaction_id WHERE lt.transfer_id = ?", fixture.transferId()));
        assertEquals(1, caseAuditCount(fixture.caseId(), "CASE_APPROVED"));
    }

    @Test
    void twoConcurrentRejectionsProduceOneDecisionAndNoLedgerPosting() throws Exception {
        ReviewFixture fixture = reviewFixture();
        UUID secondAnalyst = reviewer("ANALYST", "ACTIVE");
        Csrf csrf = csrf();

        List<Integer> statuses = race(
                () -> postAs(fixture.analystId(), csrf,
                        "/api/reviews/" + fixture.caseId() + "/reject", noteJson("Rejection A")),
                () -> postAs(secondAnalyst, csrf,
                        "/api/reviews/" + fixture.caseId() + "/reject", noteJson("Rejection B"))
        );

        assertEquals(1, statuses.stream().filter(s -> s == 200).count());
        assertEquals(1, statuses.stream().filter(s -> s == 409).count());
        assertEquals("REJECTED", statusOf(fixture.caseId()));
        assertEquals(1, count("SELECT count(*) FROM transfers WHERE id = ? AND status = 'REJECTED'",
                fixture.transferId()));
        assertEquals(1, count("SELECT count(*) FROM account_holds WHERE id = ? AND status = 'RELEASED'",
                fixture.holdId()));
        assertEquals(0, count("SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?",
                fixture.transferId()));
        assertEquals(1, caseAuditCount(fixture.caseId(), "CASE_REJECTED"));
    }

    @Test
    void concurrentApproveAndRejectLeaveOneConsistentFinalState() throws Exception {
        ReviewFixture fixture = reviewFixture();
        Csrf csrf = csrf();

        List<Integer> statuses = race(
                () -> postAs(fixture.analystId(), csrf,
                        "/api/reviews/" + fixture.caseId() + "/approve", noteJson("Approve race")),
                () -> postAs(fixture.analystId(), csrf,
                        "/api/reviews/" + fixture.caseId() + "/reject", noteJson("Reject race"))
        );

        assertEquals(1, statuses.stream().filter(s -> s == 200).count());
        assertEquals(1, statuses.stream().filter(s -> s == 409).count());
        String caseStatus = statusOf(fixture.caseId());
        assertEquals(1, caseAuditCount(fixture.caseId(),
                "APPROVED".equals(caseStatus) ? "CASE_APPROVED" : "CASE_REJECTED"));
        assertEquals(0, caseAuditCount(fixture.caseId(),
                "APPROVED".equals(caseStatus) ? "CASE_REJECTED" : "CASE_APPROVED"));
        if ("APPROVED".equals(caseStatus)) {
            assertEquals("COMPLETED", transferStatus(fixture.transferId()));
            assertEquals("CAPTURED", holdStatus(fixture.holdId()));
            assertEquals(1, count("SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?",
                    fixture.transferId()));
        } else {
            assertEquals("REJECTED", caseStatus);
            assertEquals("REJECTED", transferStatus(fixture.transferId()));
            assertEquals("RELEASED", holdStatus(fixture.holdId()));
            assertEquals(0, count("SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?",
                    fixture.transferId()));
        }
    }

    private List<Integer> race(Callable<ResultActions> first, Callable<ResultActions> second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Integer> f1 = pool.submit(() -> {
                start.await();
                return first.call().andReturn().getResponse().getStatus();
            });
            Future<Integer> f2 = pool.submit(() -> {
                start.await();
                return second.call().andReturn().getResponse().getStatus();
            });
            start.countDown();
            return List.of(f1.get(60, TimeUnit.SECONDS), f2.get(60, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    private String statusOf(UUID caseId) {
        return jdbc.queryForObject("SELECT status FROM cases WHERE id = ?", String.class, caseId);
    }

    private String transferStatus(UUID transferId) {
        return jdbc.queryForObject("SELECT status FROM transfers WHERE id = ?", String.class, transferId);
    }

    private String holdStatus(UUID holdId) {
        return jdbc.queryForObject("SELECT status FROM account_holds WHERE id = ?", String.class, holdId);
    }
}

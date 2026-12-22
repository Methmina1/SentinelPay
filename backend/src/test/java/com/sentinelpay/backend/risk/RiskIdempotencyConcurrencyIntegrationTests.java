package com.sentinelpay.backend.risk;

import com.sentinelpay.backend.transfer.dto.TransferRequest;
import com.sentinelpay.backend.transfer.dto.TransferResponse;
import com.sentinelpay.backend.transfer.enums.TransferStatus;
import com.sentinelpay.backend.transfer.service.TransferService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Idempotency M1–M3 and account/concurrency N1–N2 on real PostgreSQL. */
class RiskIdempotencyConcurrencyIntegrationTests extends RiskIntegrationTestSupport {

    @Test
    void m1ReplayReturnsOriginalDecisionAndNeverDuplicatesRiskOrLedgerRows() {
        List<String> decisions = List.of("ALLOW", "STEP_UP", "HOLD", "BLOCK");
        for (String decision : decisions) {
            String currency = uniqueCurrency();
            UUID actor = user("ACTIVE");
            UUID recipientOwner = user("ACTIVE");
            UUID system = systemAccount(currency);
            UUID sender = customerAccount(actor, currency);
            UUID recipient = customerAccount(recipientOwner, currency);
            credit(system, sender, 2_000);
            configureDecision(decision, currency);
            String key = "replay-" + decision + "-" + UUID.randomUUID();
            TransferRequest req = request(sender, recipient, 1_000);

            TransferService.TransferCommandResult first =
                    transferService.createWalletTransfer(actor, req, key);
            TransferService.TransferCommandResult replay =
                    transferService.createWalletTransfer(actor, req, key);

            assertEquals(first.httpStatus(), replay.httpStatus(), decision);
            assertEquals(first.response().id(), replay.response().id(), decision);
            assertEquals(first.response().status(), replay.response().status(), decision);
            assertEquals(expectedStatus(decision), first.response().status(), decision);

            int expectedFactors = switch (decision) {
                case "ALLOW" -> 0;
                case "STEP_UP" -> 1;
                case "HOLD" -> 2;
                case "BLOCK" -> 3;
                default -> throw new IllegalArgumentException(decision);
            };
            assertEquals(1, count("SELECT count(*) FROM transfers WHERE sender_account_id = ?", sender));
            assertEquals(1, count("SELECT count(*) FROM risk_assessments WHERE transfer_id = ?",
                    first.response().id()));
            assertEquals(expectedFactors, count("""
                    SELECT count(*) FROM risk_factors f
                    JOIN risk_assessments a ON a.id = f.risk_assessment_id
                    WHERE a.transfer_id = ?
                    """, first.response().id()));
            assertEquals("ALLOW".equals(decision) ? 1 : 0, count(
                    "SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?", first.response().id()));
            assertEquals("STEP_UP".equals(decision) || "HOLD".equals(decision) ? 1 : 0,
                    count("SELECT count(*) FROM account_holds WHERE transfer_id = ?", first.response().id()));
            assertEquals("HOLD".equals(decision) ? 1 : 0,
                    count("SELECT count(*) FROM cases WHERE transfer_id = ?", first.response().id()));
            assertEquals(1, count("SELECT count(*) FROM idempotency_keys WHERE idempotency_key = ?", key));
        }
    }

    @Test
    void m2SameKeyDifferentPayloadReturns409WithoutNewTransferOrAssessment() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 10_000_000);
        String key = "different-payload-" + UUID.randomUUID();

        TransferService.TransferCommandResult first = transferService.createWalletTransfer(
                actor, request(sender, recipient, 1_000), key);

        try {
            transferService.createWalletTransfer(actor, request(sender, recipient, 2_000), key);
            throw new AssertionError("Expected 409 for conflicting payload");
        } catch (ResponseStatusException ex) {
            assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        }

        assertEquals(1, count("SELECT count(*) FROM transfers WHERE sender_account_id = ?", sender));
        assertEquals(1, count("SELECT count(*) FROM risk_assessments WHERE transfer_id = ?",
                first.response().id()));
        assertEquals(1, count("SELECT count(*) FROM idempotency_keys WHERE idempotency_key = ?", key));
    }

    @Test
    void m3ConcurrentIdenticalRequestsProduceAtMostOneTransferAndAssessment() throws Exception {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 10_000_000);
        String key = "concurrent-replay-" + UUID.randomUUID();
        TransferRequest req = request(sender, recipient, 1_000);

        List<Object> results = runConcurrently(6, () ->
                transferService.createWalletTransfer(actor, req, key));

        Set<UUID> ids = new HashSet<>();
        int successes = 0;
        for (Object result : results) {
            if (result instanceof TransferService.TransferCommandResult command) {
                successes++;
                ids.add(command.response().id());
                assertEquals(HttpStatus.CREATED, command.httpStatus());
            } else if (result instanceof ResponseStatusException ex) {
                assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
            } else {
                throw new AssertionError("Unexpected result: " + result);
            }
        }
        assertTrue(successes >= 1);
        assertEquals(1, ids.size());
        assertEquals(1, count("SELECT count(*) FROM transfers WHERE sender_account_id = ?", sender));
        assertEquals(1, count("SELECT count(*) FROM risk_assessments WHERE transfer_id = ?",
                ids.iterator().next()));
        assertEquals(0, count("SELECT count(*) FROM account_holds WHERE transfer_id = ?",
                ids.iterator().next()));
        assertEquals(0, count("SELECT count(*) FROM cases WHERE transfer_id = ?",
                ids.iterator().next()));
        assertEquals(1, count("SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?",
                ids.iterator().next()));
        assertEquals(1, count("SELECT count(*) FROM idempotency_keys WHERE idempotency_key = ?", key));
    }

    @Test
    void n1ConcurrentTransfersToDifferentRecipientsCannotOverspendSender() throws Exception {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID firstRecipientOwner = user("ACTIVE");
        UUID secondRecipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID firstRecipient = customerAccount(firstRecipientOwner, currency);
        UUID secondRecipient = customerAccount(secondRecipientOwner, currency);
        credit(system, sender, 1_000);

        java.util.concurrent.atomic.AtomicInteger counter = new java.util.concurrent.atomic.AtomicInteger();
        List<Object> results = runConcurrently(2, () ->
                transferService.createWalletTransfer(
                        actor,
                        request(sender,
                                counter.getAndIncrement() == 0 ? firstRecipient : secondRecipient,
                                1_000),
                        "overspend-" + UUID.randomUUID()
                ));

        int successes = 0;
        int conflicts = 0;
        Set<UUID> ids = new HashSet<>();
        for (Object result : results) {
            if (result instanceof TransferService.TransferCommandResult command) {
                successes++;
                ids.add(command.response().id());
                assertTrue(command.response().status() == TransferStatus.COMPLETED
                        || command.response().status() == TransferStatus.PENDING_VERIFICATION
                        || command.response().status() == TransferStatus.PENDING_REVIEW
                        || command.response().status() == TransferStatus.BLOCKED);
            } else if (result instanceof ResponseStatusException ex) {
                assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
                conflicts++;
            } else {
                throw new AssertionError("Unexpected result: " + result);
            }
        }
        assertEquals(1, successes);
        assertEquals(1, conflicts);
        assertEquals(1, count("SELECT count(*) FROM transfers WHERE sender_account_id = ?", sender));
        assertEquals(0L, available(sender));
        assertEquals(1, count("SELECT count(*) FROM risk_assessments WHERE transfer_id = ?",
                ids.iterator().next()));
        assertEquals(0, count("SELECT count(*) FROM ledger_transactions lt "
                + "JOIN transfers t ON t.id = lt.transfer_id "
                + "WHERE t.sender_account_id = ? AND t.status <> 'COMPLETED'", sender));
    }

    @Test
    void n2RapidDrainUsesLockedPreTransferBalanceUnderParallelRequests() throws Exception {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID firstOwner = user("ACTIVE");
        UUID secondOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID firstRecipient = customerAccount(firstOwner, currency);
        UUID secondRecipient = customerAccount(secondOwner, currency);
        credit(system, sender, 100_000);
        riskProperties.getRapidDrain().setRatio(new BigDecimal("0.70"));

        List<Object> results = runConcurrently(2, () ->
                transferService.createWalletTransfer(
                        actor,
                        request(sender, firstRecipient, 70_000),
                        "parallel-" + UUID.randomUUID()));

        int successes = 0;
        int conflicts = 0;
        for (Object result : results) {
            if (result instanceof TransferService.TransferCommandResult command) {
                successes++;
                assertEquals(TransferStatus.PENDING_VERIFICATION, command.response().status());
            } else if (result instanceof ResponseStatusException ex) {
                assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
                conflicts++;
            } else {
                throw new AssertionError("Unexpected result: " + result);
            }
        }
        assertEquals(1, successes);
        assertEquals(1, conflicts);
        assertEquals(100_000L, posted(sender));
        assertEquals(30_000L, available(sender));
        assertEquals(1, count("SELECT count(*) FROM risk_assessments a "
                + "JOIN transfers t ON t.id = a.transfer_id "
                + "WHERE t.sender_account_id = ?", sender));
        assertEquals(1, count("SELECT count(*) FROM risk_factors f "
                + "JOIN risk_assessments a ON a.id = f.risk_assessment_id "
                + "JOIN transfers t ON t.id = a.transfer_id "
                + "WHERE t.sender_account_id = ? AND f.factor_code = 'RAPID_ACCOUNT_DRAIN'", sender));
        assertEquals(0, count("SELECT count(*) FROM ledger_transactions lt "
                + "JOIN transfers t ON t.id = lt.transfer_id "
                + "WHERE t.sender_account_id = ?", sender));
    }

    private void configureDecision(String decision, String currency) {
        switch (decision) {
            case "ALLOW" -> {
                // Defaults produce no triggered rules for a small first transfer.
            }
            case "STEP_UP" -> riskProperties.getRapidDrain().setRatio(new BigDecimal("0.01"));
            case "HOLD" -> {
                riskProperties.getVelocity().setMaxTransfersWindow1(0);
                riskProperties.getRapidDrain().setRatio(new BigDecimal("0.01"));
            }
            case "BLOCK" -> {
                riskProperties.getVelocity().setMaxTransfersWindow1(0);
                riskProperties.getRapidDrain().setRatio(new BigDecimal("0.01"));
                thresholdFor(currency, 100);
            }
            default -> throw new IllegalArgumentException(decision);
        }
    }

    private TransferStatus expectedStatus(String decision) {
        return switch (decision) {
            case "ALLOW" -> TransferStatus.COMPLETED;
            case "STEP_UP" -> TransferStatus.PENDING_VERIFICATION;
            case "HOLD" -> TransferStatus.PENDING_REVIEW;
            case "BLOCK" -> TransferStatus.BLOCKED;
            default -> throw new IllegalArgumentException(decision);
        };
    }

    private List<Object> runConcurrently(int threads, Callable<Object> action) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        return action.call();
                    } catch (Exception ex) {
                        return ex;
                    }
                }));
            }
            start.countDown();
            List<Object> results = new java.util.ArrayList<>();
            for (Future<Object> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}

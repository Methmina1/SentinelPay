package com.sentinelpay.backend.transfer.service;

import com.sentinelpay.backend.PostgresIntegrationTestSupport;
import com.sentinelpay.backend.account.repository.AccountBalanceRepository;
import com.sentinelpay.backend.ledger.services.LedgerService;
import com.sentinelpay.backend.transfer.dto.TransferRequest;
import com.sentinelpay.backend.transfer.dto.TransferResponse;
import com.sentinelpay.backend.transfer.enums.TransferKind;
import com.sentinelpay.backend.transfer.enums.TransferStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
class TransferServiceIntegrationTests extends PostgresIntegrationTestSupport {

    private static final AtomicInteger CURRENCY_SEQUENCE = new AtomicInteger();

    @Autowired private TransferService transferService;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transactions;
    @Autowired private LedgerService ledgerService;
    @Autowired private AccountBalanceRepository balances;

    @Test
    void successfulWalletTransferPostsBalancedLedgerAndCompletesTransfer() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 10_000);
        String key = "transfer-" + UUID.randomUUID();

        TransferService.TransferCommandResult result = transferService.createWalletTransfer(
                actor, request(sender, recipient, 2_500), key);

        TransferResponse response = result.response();
        assertEquals(HttpStatus.CREATED, result.httpStatus());
        assertEquals(TransferStatus.COMPLETED, response.status());
        assertEquals(TransferKind.WALLET_TRANSFER, response.transferKind());
        assertEquals(currency, response.currencyCode());
        assertNotNull(response.completedAt());

        assertEquals("COMPLETED", statusOf(response.id()));
        assertEquals("WALLET_TRANSFER", jdbc.queryForObject(
                "SELECT transfer_kind FROM transfers WHERE id = ?", String.class, response.id()));
        assertEquals(2, count(
                "SELECT count(*) FROM ledger_entries e "
                        + "JOIN ledger_transactions lt ON lt.id = e.ledger_transaction_id "
                        + "WHERE lt.transfer_id = ?", response.id()));
        assertEquals(-2_500L, deltaFor(response.id(), sender));
        assertEquals(2_500L, deltaFor(response.id(), recipient));

        assertEquals(7_500L, available(sender));
        assertEquals(2_500L, available(recipient));

        assertEquals("COMPLETED", jdbc.queryForObject(
                "SELECT state FROM idempotency_keys "
                        + "WHERE actor_user_id = ? AND operation = 'CREATE_TRANSFER' "
                        + "AND idempotency_key = ?", String.class, actor, key));
        assertEquals(response.id(), jdbc.queryForObject(
                "SELECT transfer_id FROM idempotency_keys "
                        + "WHERE actor_user_id = ? AND operation = 'CREATE_TRANSFER' "
                        + "AND idempotency_key = ?", UUID.class, actor, key));
    }

    @Test
    void insufficientBalanceIsRejectedWithoutCreatingTransferOrPosting() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 100);
        String key = "transfer-" + UUID.randomUUID();

        assertStatus(HttpStatus.CONFLICT, () -> transferService.createWalletTransfer(
                actor, request(sender, recipient, 200), key));

        assertEquals(0, count(
                "SELECT count(*) FROM transfers WHERE sender_account_id = ?", sender));
        assertEquals(0, count(
                "SELECT count(*) FROM idempotency_keys WHERE idempotency_key = ?", key));
        assertEquals(100L, available(sender));
        assertEquals(0L, available(recipient));
    }

    @Test
    void senderCannotUseAnotherUsersAccount() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID other = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID otherSender = customerAccount(other, currency);
        UUID actorRecipient = customerAccount(actor, currency);
        credit(system, otherSender, 1_000);

        assertStatus(HttpStatus.FORBIDDEN, () -> transferService.createWalletTransfer(
                actor,
                request(otherSender, actorRecipient, 100),
                "transfer-" + UUID.randomUUID()
        ));

        assertEquals(0, count(
                "SELECT count(*) FROM transfers WHERE sender_account_id = ?", otherSender));
    }

    @Test
    void customerCannotUseSystemAccountAsSender() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID recipient = customerAccount(actor, currency);

        assertStatus(HttpStatus.FORBIDDEN, () -> transferService.createWalletTransfer(
                actor,
                request(system, recipient, 100),
                "transfer-" + UUID.randomUUID()
        ));
    }

    @Test
    void recipientAccountMustExist() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        credit(system, sender, 1_000);

        assertStatus(HttpStatus.NOT_FOUND, () -> transferService.createWalletTransfer(
                actor,
                request(sender, UUID.randomUUID(), 100),
                "transfer-" + UUID.randomUUID()
        ));
    }

    @Test
    void selfTransferIsRejected() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID account = customerAccount(actor, currency);

        assertStatus(HttpStatus.BAD_REQUEST, () -> transferService.createWalletTransfer(
                actor,
                request(account, account, 100),
                "transfer-" + UUID.randomUUID()
        ));
    }

    @Test
    void crossCurrencyTransferIsRejected() {
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID senderSystem = systemAccount("USD");
        UUID sender = customerAccount(actor, "USD");
        UUID recipient = customerAccount(recipientOwner, "EUR");
        credit(senderSystem, sender, 1_000);

        assertStatus(HttpStatus.BAD_REQUEST, () -> transferService.createWalletTransfer(
                actor,
                request(sender, recipient, 100),
                "transfer-" + UUID.randomUUID()
        ));

        assertEquals(1_000L, available(sender));
    }

    @Test
    void disabledAccountOwnersCannotInitiateOrReceiveTransfers() {
        String currency = uniqueCurrency();
        UUID disabledSenderOwner = user("DISABLED");
        UUID system = systemAccount(currency);
        UUID disabledSender = customerAccount(disabledSenderOwner, currency);
        UUID activeRecipientOwner = user("ACTIVE");
        UUID activeRecipient = customerAccount(activeRecipientOwner, currency);
        credit(system, disabledSender, 1_000);

        assertStatus(HttpStatus.FORBIDDEN, () -> transferService.createWalletTransfer(
                disabledSenderOwner,
                request(disabledSender, activeRecipient, 100),
                "transfer-" + UUID.randomUUID()
        ));

        UUID activeSenderOwner = user("ACTIVE");
        UUID activeSender = customerAccount(activeSenderOwner, currency);
        UUID disabledRecipientOwner = user("DISABLED");
        UUID disabledRecipient = customerAccount(disabledRecipientOwner, currency);
        credit(system, activeSender, 1_000);

        assertStatus(HttpStatus.FORBIDDEN, () -> transferService.createWalletTransfer(
                activeSenderOwner,
                request(activeSender, disabledRecipient, 100),
                "transfer-" + UUID.randomUUID()
        ));
    }

    @Test
    void sameIdempotencyKeyAndRequestReturnsOriginalTransfer() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 1_000);
        String key = "transfer-" + UUID.randomUUID();
        TransferRequest request = request(sender, recipient, 400);

        TransferService.TransferCommandResult firstResult = transferService.createWalletTransfer(actor, request, key);
        TransferService.TransferCommandResult replayResult = transferService.createWalletTransfer(actor, request, key);
        TransferResponse first = firstResult.response();
        TransferResponse replay = replayResult.response();

        assertEquals(first.id(), replay.id());
        assertEquals(TransferStatus.COMPLETED, replay.status());
        assertEquals(1, count(
                "SELECT count(*) FROM transfers WHERE sender_account_id = ?", sender));
        assertEquals(2, count(
                "SELECT count(*) FROM ledger_entries e "
                        + "JOIN ledger_transactions lt ON lt.id = e.ledger_transaction_id "
                        + "WHERE lt.transfer_id = ?", first.id()));
    }

    @Test
    void sameIdempotencyKeyWithDifferentRequestReturnsConflict() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 1_000);
        String key = "transfer-" + UUID.randomUUID();

        TransferService.TransferCommandResult firstResult = transferService.createWalletTransfer(
                actor, request(sender, recipient, 100), key);
        TransferResponse first = firstResult.response();

        assertStatus(HttpStatus.CONFLICT, () -> transferService.createWalletTransfer(
                actor, request(sender, recipient, 200), key));

        assertEquals(1, count(
                "SELECT count(*) FROM transfers WHERE sender_account_id = ?", sender));
        assertEquals(first.id(), jdbc.queryForObject(
                "SELECT transfer_id FROM idempotency_keys "
                        + "WHERE actor_user_id = ? AND operation = 'CREATE_TRANSFER' "
                        + "AND idempotency_key = ?", UUID.class, actor, key));
    }

    @Test
    void customerCannotRetrieveAnotherCustomersTransfer() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID outsider = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 1_000);

        TransferService.TransferCommandResult createdResult = transferService.createWalletTransfer(
                actor,
                request(sender, recipient, 100),
                "transfer-" + UUID.randomUUID()
        );
        TransferResponse created = createdResult.response();

        assertEquals(created.id(),
                transferService.getTransferForUser(actor, created.id()).id());
        assertEquals(created.id(),
                transferService.getTransferForUser(recipientOwner, created.id()).id());
        assertStatus(HttpStatus.NOT_FOUND,
                () -> transferService.getTransferForUser(outsider, created.id()));
    }

    @Test
    void paginationOnlyReturnsTransfersOwnedByTheAuthenticatedUser() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID firstRecipientOwner = user("ACTIVE");
        UUID secondRecipientOwner = user("ACTIVE");
        UUID outsider = user("ACTIVE");
        UUID outsiderRecipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID firstRecipient = customerAccount(firstRecipientOwner, currency);
        UUID secondRecipient = customerAccount(secondRecipientOwner, currency);
        UUID outsiderSender = customerAccount(outsider, currency);
        UUID outsiderRecipient = customerAccount(outsiderRecipientOwner, currency);
        credit(system, sender, 1_000);
        credit(system, outsiderSender, 1_000);

        TransferService.TransferCommandResult mine1Result = transferService.createWalletTransfer(
                actor,
                request(sender, firstRecipient, 100),
                "transfer-" + UUID.randomUUID()
        );
        TransferService.TransferCommandResult mine2Result = transferService.createWalletTransfer(
                actor,
                request(sender, secondRecipient, 100),
                "transfer-" + UUID.randomUUID()
        );
        TransferService.TransferCommandResult otherResult = transferService.createWalletTransfer(
                outsider,
                request(outsiderSender, outsiderRecipient, 100),
                "transfer-" + UUID.randomUUID()
        );
        TransferResponse mine1 = mine1Result.response();
        TransferResponse mine2 = mine2Result.response();
        TransferResponse other = otherResult.response();

        Page<TransferResponse> page = transferService.getMyTransfers(
                actor, org.springframework.data.domain.PageRequest.of(0, 100));
        Set<UUID> visibleIds = page.getContent().stream()
                .map(TransferResponse::id)
                .collect(Collectors.toSet());

        // The simulated deposit that funded the sender is also visible because
        // the authenticated user owns its recipient account.
        assertEquals(3, page.getTotalElements());
        assertEquals(50, page.getSize());
        assertTrue(visibleIds.contains(mine1.id()));
        assertTrue(visibleIds.contains(mine2.id()));
        assertFalse(visibleIds.contains(other.id()));

        List<TransferResponse> content = page.getContent();
        assertTrue(content.get(0).createdAt().isAfter(content.get(1).createdAt())
                || content.get(0).createdAt().equals(content.get(1).createdAt()));
    }

    @Test
    void concurrentTransfersCannotOverspendTheSameAccount() throws Exception {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID firstRecipientOwner = user("ACTIVE");
        UUID secondRecipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID firstRecipient = customerAccount(firstRecipientOwner, currency);
        UUID secondRecipient = customerAccount(secondRecipientOwner, currency);
        credit(system, sender, 1_000);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Object> first = pool.submit(() -> runAfter(start, () ->
                    transferService.createWalletTransfer(
                            actor,
                            request(sender, firstRecipient, 1_000),
                            "concurrent-" + UUID.randomUUID()
                    )));
            Future<Object> second = pool.submit(() -> runAfter(start, () ->
                    transferService.createWalletTransfer(
                            actor,
                            request(sender, secondRecipient, 1_000),
                            "concurrent-" + UUID.randomUUID()
                    )));

            start.countDown();
            Object firstResult = first.get(30, TimeUnit.SECONDS);
            Object secondResult = second.get(30, TimeUnit.SECONDS);

            int successes = 0;
            int conflicts = 0;
            for (Object result : List.of(firstResult, secondResult)) {
                if (result instanceof TransferService.TransferCommandResult command) {
                    successes++;
                    assertTrue(command.response().status() == TransferStatus.COMPLETED
                            || command.response().status() == TransferStatus.PENDING_VERIFICATION
                            || command.response().status() == TransferStatus.PENDING_REVIEW
                            || command.response().status() == TransferStatus.BLOCKED);
                } else if (result instanceof ResponseStatusException ex
                        && ex.getStatusCode() == HttpStatus.CONFLICT) {
                    conflicts++;
                }
            }

            assertEquals(1, successes);
            assertEquals(1, conflicts);
        } finally {
            pool.shutdownNow();
        }

        assertEquals(0L, available(sender));
        assertEquals(1, count(
                "SELECT count(*) FROM transfers WHERE sender_account_id = ?", sender));
    }

    private Object runAfter(CountDownLatch latch, java.util.concurrent.Callable<Object> action)
            throws Exception {
        latch.await();
        try {
            return action.call();
        } catch (Exception ex) {
            return ex;
        }
    }

    private UUID user(String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users(id, email, password_hash, role, status)
                VALUES (?, ?, 'test-hash', 'CUSTOMER', ?)
                """, id, "transfer-" + id + "@example.com", status);
        return id;
    }

    private UUID customerAccount(UUID ownerUserId, String currency) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO accounts(id, owner_user_id, account_type, currency_code)
                VALUES (?, ?, 'CUSTOMER', ?)
                """, id, ownerUserId, currency);
        return id;
    }

    private UUID systemAccount(String currency) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO accounts(id, account_type, currency_code)
                VALUES (?, 'SYSTEM', ?)
                """, id, currency);
        return id;
    }

    private void credit(UUID systemAccount, UUID account, long amountMinor) {
        UUID deposit = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO transfers
                    (id, sender_account_id, recipient_account_id, amount_minor, transfer_kind)
                VALUES (?, ?, ?, ?, 'SIMULATED_DEPOSIT')
                """, deposit, systemAccount, account, amountMinor);

        transactions.executeWithoutResult(status -> {
            jdbc.update("""
                    UPDATE transfers SET status = 'COMPLETED', completed_at = now()
                    WHERE id = ?
                    """, deposit);
            ledgerService.postOriginalTransfer(
                    deposit, systemAccount, account, amountMinor);
        });
    }

    private TransferRequest request(UUID sender, UUID recipient, long amountMinor) {
        return new TransferRequest(sender, recipient, amountMinor);
    }

    private String statusOf(UUID transferId) {
        return jdbc.queryForObject(
                "SELECT status FROM transfers WHERE id = ?", String.class, transferId);
    }

    private long deltaFor(UUID transferId, UUID accountId) {
        return jdbc.queryForObject("""
                SELECT e.amount_delta_minor
                FROM ledger_entries e
                JOIN ledger_transactions lt ON lt.id = e.ledger_transaction_id
                WHERE lt.transfer_id = ? AND e.account_id = ?
                """, Long.class, transferId, accountId);
    }

    private long available(UUID accountId) {
        return balances.findBalanceByAccountId(accountId).orElseThrow().getAvailableMinor();
    }

    private int count(String sql, Object... arguments) {
        return jdbc.queryForObject(sql, Integer.class, arguments);
    }

    private static void assertStatus(HttpStatus expected, org.junit.jupiter.api.function.Executable action) {
        assertEquals(expected, assertThrows(ResponseStatusException.class, action).getStatusCode());
    }

    private static String uniqueCurrency() {
        int value = CURRENCY_SEQUENCE.getAndIncrement();
        return "T" + (char) ('A' + (value / 26) % 26) + (char) ('A' + value % 26);
    }
}

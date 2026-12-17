package com.sentinelpay.backend.transfer.service;

import com.sentinelpay.backend.PostgresIntegrationTestSupport;
import com.sentinelpay.backend.account.repository.AccountBalanceRepository;
import com.sentinelpay.backend.ledger.services.LedgerService;
import com.sentinelpay.backend.transfer.dto.TransferRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

@SpringBootTest
class TransferServiceRollbackIntegrationTests extends PostgresIntegrationTestSupport {

    private static final AtomicInteger CURRENCY_SEQUENCE = new AtomicInteger();

    @MockitoBean private LedgerService ledgerService;

    @Autowired private TransferService transferService;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transactions;
    @Autowired private AccountBalanceRepository balances;

    @Test
    void ledgerPostingFailureRollsBackTransferAndIdempotencyClaim() {
        String currency = uniqueCurrency();
        UUID actor = user();
        UUID recipientOwner = user();
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 1_000);
        String key = "rollback-" + UUID.randomUUID();

        doThrow(new IllegalStateException("ledger unavailable"))
                .when(ledgerService)
                .postOriginalTransfer(any(UUID.class), any(UUID.class), any(UUID.class), anyLong());

        assertThrows(IllegalStateException.class, () -> transactions.executeWithoutResult(status ->
                transferService.createWalletTransfer(
                        actor,
                        new TransferRequest(sender, recipient, 400),
                        key
                )));

        verify(ledgerService).postOriginalTransfer(
                any(UUID.class), any(UUID.class), any(UUID.class), anyLong());

        assertEquals(0, count(
                "SELECT count(*) FROM transfers WHERE sender_account_id = ?", sender));
        assertEquals(0, count(
                "SELECT count(*) FROM idempotency_keys WHERE idempotency_key = ?", key));
        assertEquals(1_000L, balances.findBalanceByAccountId(sender)
                .orElseThrow()
                .getAvailableMinor());
    }

    private UUID user() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users(id, email, password_hash, role, status)
                VALUES (?, ?, 'test-hash', 'CUSTOMER', 'ACTIVE')
                """, id, "rollback-" + id + "@example.com");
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

    private int count(String sql, Object... arguments) {
        return jdbc.queryForObject(sql, Integer.class, arguments);
    }

    private static String uniqueCurrency() {
        int value = CURRENCY_SEQUENCE.getAndIncrement();
        return "R" + (char) ('A' + (value / 26) % 26) + (char) ('A' + value % 26);
    }
}

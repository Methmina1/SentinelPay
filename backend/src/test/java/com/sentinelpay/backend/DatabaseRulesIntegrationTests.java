package com.sentinelpay.backend;

import com.sentinelpay.backend.account.repository.AccountBalanceRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
class DatabaseRulesIntegrationTests extends PostgresIntegrationTestSupport {

    private static final UUID LKR_SYSTEM_ACCOUNT =
            UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final AtomicInteger CURRENCY_SEQUENCE = new AtomicInteger();

    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transactions;
    @Autowired private AccountBalanceRepository balances;

    @Test
    void freshSchemaProvidesSeedAccountAndZeroBalance() {
        assertEquals("SYSTEM", jdbc.queryForObject(
                "SELECT account_type FROM accounts WHERE id = ?", String.class, LKR_SYSTEM_ACCOUNT));
        assertBalance(LKR_SYSTEM_ACCOUNT, 0, 0, 0);
    }

    @Test
    void transfersRequireValidAccountsCurrenciesAndPositiveAmounts() {
        String currency = uniqueCurrency();
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(currency);
        UUID recipient = customerAccount(currency);
        UUID otherCurrencyAccount = customerAccount(uniqueCurrency());

        assertThrows(DataAccessException.class,
                () -> insertTransfer(sender, recipient, 0, "WALLET_TRANSFER"));
        assertThrows(DataAccessException.class,
                () -> insertTransfer(sender, sender, 100, "WALLET_TRANSFER"));
        assertThrows(DataAccessException.class,
                () -> insertTransfer(sender, otherCurrencyAccount, 100, "WALLET_TRANSFER"));
        assertThrows(DataAccessException.class,
                () -> insertTransfer(system, recipient, 100, "WALLET_TRANSFER"));
        assertThrows(DataAccessException.class,
                () -> insertTransfer(sender, recipient, 100, "SIMULATED_DEPOSIT"));

        UUID valid = insertTransfer(system, recipient, 100, "SIMULATED_DEPOSIT");
        assertEquals("REQUESTED", jdbc.queryForObject(
                "SELECT status FROM transfers WHERE id = ?", String.class, valid));
    }

    @Test
    void completedPostingUpdatesBalancesAndReversalRestoresThem() {
        String currency = uniqueCurrency();
        UUID system = systemAccount(currency);
        UUID customer = customerAccount(currency);
        UUID transfer = insertTransfer(system, customer, 1000, "SIMULATED_DEPOSIT");
        UUID original = UUID.randomUUID();

        transactions.executeWithoutResult(status -> {
            jdbc.update("UPDATE transfers SET status = 'COMPLETED', completed_at = now() WHERE id = ?", transfer);
            insertLedgerGroup(original, transfer, "ORIGINAL", null,
                    system, -1000, customer, 1000);
        });

        assertBalance(system, -1000, 0, -1000);
        assertBalance(customer, 1000, 0, 1000);

        transactions.executeWithoutResult(status -> {
            jdbc.update("UPDATE transfers SET status = 'REVERSED' WHERE id = ?", transfer);
            insertLedgerGroup(UUID.randomUUID(), transfer, "REVERSAL", original,
                    system, 1000, customer, -1000);
        });

        assertBalance(customer, 0, 0, 0);
        assertBalance(system, 0, 0, 0);
    }

    @Test
    void activeHoldReducesAvailableBalanceUntilReleased() {
        String currency = uniqueCurrency();
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(currency);
        UUID recipient = customerAccount(currency);
        UUID deposit = insertTransfer(system, sender, 1000, "SIMULATED_DEPOSIT");
        transactions.executeWithoutResult(status -> {
            jdbc.update("UPDATE transfers SET status = 'COMPLETED', completed_at = now() WHERE id = ?", deposit);
            insertLedgerGroup(UUID.randomUUID(), deposit, "ORIGINAL", null,
                    system, -1000, sender, 1000);
        });

        UUID pending = insertTransfer(sender, recipient, 300, "WALLET_TRANSFER");
        UUID hold = UUID.randomUUID();
        jdbc.update("INSERT INTO account_holds(id, transfer_id, status) VALUES (?, ?, 'ACTIVE')", hold, pending);
        assertBalance(sender, 1000, 300, 700);

        jdbc.update("UPDATE account_holds SET status = 'RELEASED', closed_at = now() WHERE id = ?", hold);
        assertBalance(sender, 1000, 0, 1000);
    }

    @Test
    void completedTransferRequiresBalancedPostingInTheSameTransaction() {
        String currency = uniqueCurrency();
        UUID system = systemAccount(currency);
        UUID recipient = customerAccount(currency);
        UUID transfer = insertTransfer(system, recipient, 500, "SIMULATED_DEPOSIT");

        assertThrows(RuntimeException.class, () -> transactions.executeWithoutResult(status ->
                jdbc.update("UPDATE transfers SET status = 'COMPLETED', completed_at = now() WHERE id = ?", transfer)));
        assertEquals("REQUESTED", jdbc.queryForObject(
                "SELECT status FROM transfers WHERE id = ?", String.class, transfer));

        assertThrows(RuntimeException.class, () -> transactions.executeWithoutResult(status -> {
            jdbc.update("UPDATE transfers SET status = 'COMPLETED', completed_at = now() WHERE id = ?", transfer);
            insertLedgerGroup(UUID.randomUUID(), transfer, "ORIGINAL", null,
                    system, -400, recipient, 400);
        }));
        assertEquals(0L, jdbc.queryForObject(
                "SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?", Long.class, transfer));
        assertBalance(recipient, 0, 0, 0);
    }

    @Test
    void acceptedFinancialTermsAndAuditEventsAreImmutable() {
        String currency = uniqueCurrency();
        UUID sender = customerAccount(currency);
        UUID recipient = customerAccount(currency);
        UUID transfer = insertTransfer(sender, recipient, 100, "WALLET_TRANSFER");

        assertThrows(DataAccessException.class,
                () -> jdbc.update("UPDATE accounts SET currency_code = 'USD' WHERE id = ?", sender));
        assertThrows(DataAccessException.class,
                () -> jdbc.update("UPDATE transfers SET amount_minor = 200 WHERE id = ?", transfer));
        assertEquals(100L, jdbc.queryForObject(
                "SELECT amount_minor FROM transfers WHERE id = ?", Long.class, transfer));

        UUID event = UUID.randomUUID();
        jdbc.update("INSERT INTO audit_events(id, event_type, correlation_id) VALUES (?, 'TEST', ?)",
                event, UUID.randomUUID());
        assertThrows(DataAccessException.class,
                () -> jdbc.update("UPDATE audit_events SET details = 'changed' WHERE id = ?", event));
        assertThrows(DataAccessException.class,
                () -> jdbc.update("DELETE FROM audit_events WHERE id = ?", event));
    }

    @Test
    void idempotencyKeyIsUniquePerActorAndOperation() {
        UUID actor = user();
        String key = "request-" + UUID.randomUUID();
        String hash = "a".repeat(64);
        jdbc.update("""
                INSERT INTO idempotency_keys(actor_user_id, operation, idempotency_key, request_hash)
                VALUES (?, 'CREATE_TRANSFER', ?, ?)
                """, actor, key, hash);

        assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO idempotency_keys(actor_user_id, operation, idempotency_key, request_hash)
                VALUES (?, 'CREATE_TRANSFER', ?, ?)
                """, actor, key, hash));
        jdbc.update("""
                INSERT INTO idempotency_keys(actor_user_id, operation, idempotency_key, request_hash)
                VALUES (?, 'OTHER_OPERATION', ?, ?)
                """, actor, key, hash);
    }

    @Test
    void riskAndReviewRecordsRejectInvalidStates() {
        String currency = uniqueCurrency();
        UUID sender = customerAccount(currency);
        UUID recipient = customerAccount(currency);
        UUID transfer = insertTransfer(sender, recipient, 100, "WALLET_TRANSFER");

        assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO risk_assessments(transfer_id, score, scoring_source, decision)
                VALUES (?, 1.1, 'RULES_ONLY', 'HOLD')
                """, transfer));

        UUID assessment = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO risk_assessments(id, transfer_id, score, scoring_source, decision)
                VALUES (?, ?, 0.75, 'RULES_ONLY', 'HOLD')
                """, assessment, transfer);
        jdbc.update("""
                INSERT INTO risk_factors(risk_assessment_id, factor_rank, factor_type, factor_code, explanation)
                VALUES (?, 1, 'RULE', 'VELOCITY', 'High request rate')
                """, assessment);
        assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO risk_factors(risk_assessment_id, factor_rank, factor_type, factor_code, explanation)
                VALUES (?, 1, 'RULE', 'AMOUNT', 'Unusual amount')
                """, assessment));

        assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO account_holds(transfer_id, status, closed_at)
                VALUES (?, 'ACTIVE', now())
                """, transfer));
        assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO cases(transfer_id, status)
                VALUES (?, 'APPROVED')
                """, transfer));
        jdbc.update("INSERT INTO cases(transfer_id, status) VALUES (?, 'OPEN')", transfer);
    }

    @Test
    void committedLedgerHistoryCannotBeChangedOrExtended() {
        String currency = uniqueCurrency();
        UUID system = systemAccount(currency);
        UUID recipient = customerAccount(currency);
        UUID unrelated = customerAccount(currency);
        UUID transfer = insertTransfer(system, recipient, 200, "SIMULATED_DEPOSIT");
        UUID ledgerGroup = UUID.randomUUID();
        transactions.executeWithoutResult(status -> {
            jdbc.update("UPDATE transfers SET status = 'COMPLETED', completed_at = now() WHERE id = ?", transfer);
            insertLedgerGroup(ledgerGroup, transfer, "ORIGINAL", null,
                    system, -200, recipient, 200);
        });

        assertThrows(DataAccessException.class, () -> jdbc.update("""
                UPDATE ledger_entries SET amount_delta_minor = 201
                WHERE ledger_transaction_id = ? AND account_id = ?
                """, ledgerGroup, recipient));
        assertThrows(DataAccessException.class, () -> jdbc.update("""
                DELETE FROM ledger_transactions WHERE id = ?
                """, ledgerGroup));
        assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO ledger_entries(ledger_transaction_id, account_id, amount_delta_minor)
                VALUES (?, ?, 1)
                """, ledgerGroup, unrelated));
        assertBalance(recipient, 200, 0, 200);
    }

    private UUID user() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users(id, email, password_hash, role)
                VALUES (?, ?, 'test-hash', 'CUSTOMER')
                """, id, "db-" + id + "@example.com");
        return id;
    }

    private UUID customerAccount(String currency) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO accounts(id, owner_user_id, account_type, currency_code)
                VALUES (?, ?, 'CUSTOMER', ?)
                """, id, user(), currency);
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

    private static String uniqueCurrency() {
        int value = CURRENCY_SEQUENCE.getAndIncrement();
        return "Q" + (char) ('A' + value / 26) + (char) ('A' + value % 26);
    }

    private UUID insertTransfer(UUID sender, UUID recipient, long amount, String kind) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO transfers(id, sender_account_id, recipient_account_id, amount_minor, transfer_kind)
                VALUES (?, ?, ?, ?, ?)
                """, id, sender, recipient, amount, kind);
        return id;
    }

    private void insertLedgerGroup(UUID id, UUID transfer, String type, UUID original,
                                   UUID sender, long senderDelta, UUID recipient, long recipientDelta) {
        jdbc.update("""
                INSERT INTO ledger_transactions(id, transfer_id, posting_type, reverses_ledger_transaction_id)
                VALUES (?, ?, ?, ?)
                """, id, transfer, type, original);
        jdbc.update("""
                INSERT INTO ledger_entries(ledger_transaction_id, account_id, amount_delta_minor)
                VALUES (?, ?, ?), (?, ?, ?)
                """, id, sender, senderDelta, id, recipient, recipientDelta);
    }

    private void assertBalance(UUID account, long posted, long reserved, long available) {
        AccountBalanceRepository.BalanceRow row = balances.findBalanceByAccountId(account).orElseThrow();
        assertEquals(posted, row.getPostedBalanceMinor());
        assertEquals(reserved, row.getReservedMinor());
        assertEquals(available, row.getAvailableMinor());
    }
}

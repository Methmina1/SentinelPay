package com.sentinelpay.backend.ledger.repository;

import com.sentinelpay.backend.PostgresIntegrationTestSupport;
import com.sentinelpay.backend.ledger.entity.LedgerEntry;
import com.sentinelpay.backend.ledger.entity.LedgerTransaction;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class LedgerPostingRepositoryIntegrationTests extends PostgresIntegrationTestSupport {

    private static final AtomicInteger CURRENCY_SEQUENCE = new AtomicInteger(100);

    @Autowired private LedgerPostingRepository repository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transactions;

    @Test
    void insertsOriginalPostingAndFindsEntriesByTransferAndAccount() {
        String currency = uniqueCurrency();
        UUID system = systemAccount(currency);
        UUID customer = customerAccount(currency);
        UUID transfer = insertTransfer(system, customer, 1000, "SIMULATED_DEPOSIT");

        UUID txId = transactions.execute(status -> {
            jdbc.update("UPDATE transfers SET status = 'COMPLETED', completed_at = now() WHERE id = ?", transfer);
            UUID ledgerTxId = repository.insertLedgerTransaction(LedgerTransaction.original(transfer));
            UUID debitId = repository.insertLedgerEntry(LedgerEntry.debit(ledgerTxId, system, 1000));
            UUID creditId = repository.insertLedgerEntry(LedgerEntry.credit(ledgerTxId, customer, 1000));
            assertNotNull(ledgerTxId);
            assertNotNull(debitId);
            assertNotNull(creditId);
            assertNotEquals(debitId, creditId);
            return ledgerTxId;
        });

        assertEquals(txId, repository.findOriginalPostingIdByTransferId(transfer).orElseThrow());

        List<LedgerPostingRepository.LedgerEntryRow> byTransfer = repository.findEntriesByTransferId(transfer);
        assertEquals(2, byTransfer.size());
        assertTrue(byTransfer.stream().anyMatch(e -> e.accountId().equals(system) && e.amountDeltaMinor() == -1000));
        assertTrue(byTransfer.stream().anyMatch(e -> e.accountId().equals(customer) && e.amountDeltaMinor() == 1000));
        assertTrue(byTransfer.stream().allMatch(e -> e.ledgerTransactionId().equals(txId)));
        assertTrue(byTransfer.stream().allMatch(e -> e.createdAt() != null && e.id() != null));

        List<LedgerPostingRepository.LedgerEntryRow> customerHistory = repository.findEntriesByAccountId(customer, 10, 0);
        assertEquals(1, customerHistory.size());
        assertEquals(customer, customerHistory.get(0).accountId());
        assertEquals(1000, customerHistory.get(0).amountDeltaMinor());
    }

    @Test
    void insertsReversalPostingAndReturnsBothPostingEntries() {
        String currency = uniqueCurrency();
        UUID system = systemAccount(currency);
        UUID customer = customerAccount(currency);
        UUID transfer = insertTransfer(system, customer, 500, "SIMULATED_DEPOSIT");

        UUID originalTxId = transactions.execute(status -> {
            jdbc.update("UPDATE transfers SET status = 'COMPLETED', completed_at = now() WHERE id = ?", transfer);
            UUID id = repository.insertLedgerTransaction(LedgerTransaction.original(transfer));
            repository.insertLedgerEntry(LedgerEntry.debit(id, system, 500));
            repository.insertLedgerEntry(LedgerEntry.credit(id, customer, 500));
            return id;
        });

        transactions.executeWithoutResult(status -> {
            jdbc.update("UPDATE transfers SET status = 'REVERSED' WHERE id = ?", transfer);
            UUID reversalId = repository.insertLedgerTransaction(LedgerTransaction.reversal(transfer, originalTxId));
            repository.insertLedgerEntry(LedgerEntry.debit(reversalId, customer, 500));
            repository.insertLedgerEntry(LedgerEntry.credit(reversalId, system, 500));
        });

        List<LedgerPostingRepository.LedgerEntryRow> entries = repository.findEntriesByTransferId(transfer);
        assertEquals(4, entries.size());
        long netForCustomer = entries.stream()
                .filter(e -> e.accountId().equals(customer))
                .mapToLong(LedgerPostingRepository.LedgerEntryRow::amountDeltaMinor)
                .sum();
        long netForSystem = entries.stream()
                .filter(e -> e.accountId().equals(system))
                .mapToLong(LedgerPostingRepository.LedgerEntryRow::amountDeltaMinor)
                .sum();
        assertEquals(0, netForCustomer);
        assertEquals(0, netForSystem);
    }

    @Test
    void paginationValidationRejectsInvalidArguments() {
        UUID accountId = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> {
            try {
                repository.findEntriesByAccountId(accountId, 0, 0);
            } catch (RuntimeException e) {
                throw unwrap(e);
            }
        });
        assertThrows(IllegalArgumentException.class, () -> {
            try {
                repository.findEntriesByAccountId(accountId, 101, 0);
            } catch (RuntimeException e) {
                throw unwrap(e);
            }
        });
        assertThrows(IllegalArgumentException.class, () -> {
            try {
                repository.findEntriesByAccountId(accountId, 10, -1);
            } catch (RuntimeException e) {
                throw unwrap(e);
            }
        });
    }

    private static RuntimeException unwrap(RuntimeException e) {
        Throwable cur = e;
        while (cur != null) {
            if (cur instanceof IllegalArgumentException iae) return iae;
            cur = cur.getCause();
        }
        return e;
    }

    private UUID user() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users(id, email, password_hash, role)
                VALUES (?, ?, 'test-hash', 'CUSTOMER')
                """, id, "ledger-" + id + "@example.com");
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
        return "R" + (char) ('A' + (value / 26) % 26) + (char) ('A' + value % 26);
    }

    private UUID insertTransfer(UUID sender, UUID recipient, long amount, String kind) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO transfers(id, sender_account_id, recipient_account_id, amount_minor, transfer_kind)
                VALUES (?, ?, ?, ?, ?)
                """, id, sender, recipient, amount, kind);
        return id;
    }
}

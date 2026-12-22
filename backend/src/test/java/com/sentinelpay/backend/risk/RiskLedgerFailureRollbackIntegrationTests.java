package com.sentinelpay.backend.risk;

import com.sentinelpay.backend.ledger.services.LedgerService;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;

/** Fail-closed ledger failure verification O3 against real PostgreSQL. */
class RiskLedgerFailureRollbackIntegrationTests extends RiskIntegrationTestSupport {

    @MockitoBean private LedgerService ledgerService;

    @Test
    void o3LedgerFailureOnAllowRollsBackAssessmentAndTransfer() {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        creditDirect(system, sender, 100_000);
        String key = "ledger-down-" + UUID.randomUUID();

        doThrow(new IllegalStateException("ledger unavailable"))
                .when(ledgerService)
                .postOriginalTransfer(any(), any(), any(), anyLong());

        assertThrows(IllegalStateException.class,
                () -> transferService.createWalletTransfer(
                        actor, request(sender, recipient, 1_000), key));

        assertEquals(0, count("SELECT count(*) FROM transfers WHERE sender_account_id = ?", sender));
        assertEquals(0, count("""
                SELECT count(*) FROM risk_assessments a
                JOIN transfers t ON t.id = a.transfer_id
                WHERE t.sender_account_id = ?
                """, sender));
        assertEquals(0, count("""
                SELECT count(*) FROM ledger_transactions lt
                JOIN transfers t ON t.id = lt.transfer_id
                WHERE t.sender_account_id = ?
                """, sender));
        assertEquals(0, count("SELECT count(*) FROM audit_events "
                + "WHERE actor_user_id = ? AND transfer_id IS NOT NULL", actor));
        assertEquals(0, count("SELECT count(*) FROM idempotency_keys WHERE idempotency_key = ?", key));
        assertEquals(100_000L, available(sender));
    }

    /** Credit via JDBC so the mocked LedgerService does not interfere with fixture setup. */
    private void creditDirect(UUID systemAccount, UUID account, long amountMinor) {
        UUID deposit = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO transfers
                    (id, sender_account_id, recipient_account_id, amount_minor, transfer_kind)
                VALUES (?, ?, ?, ?, 'SIMULATED_DEPOSIT')
                """, deposit, systemAccount, account, amountMinor);

        transactions.executeWithoutResult(status -> {
            jdbc.update("""
                    UPDATE transfers SET status = 'COMPLETED', completed_at = now() WHERE id = ?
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
}

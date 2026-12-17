package com.sentinelpay.backend.transfer.entity;

import com.sentinelpay.backend.transfer.enums.TransferKind;
import com.sentinelpay.backend.transfer.enums.TransferStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TransferEntityTests {

    private final UUID sender = UUID.randomUUID();
    private final UUID recipient = UUID.randomUUID();

    @Test
    void factoryCreatesRequestedWalletTransfer() {
        Transfer transfer = Transfer.createWalletTransfer(sender, recipient, 500);

        assertEquals(sender, transfer.getSenderAccountId());
        assertEquals(recipient, transfer.getRecipientAccountId());
        assertEquals(500L, transfer.getAmountMinor());
        assertEquals(TransferKind.WALLET_TRANSFER, transfer.getTransferKind());
        assertEquals(TransferStatus.REQUESTED, transfer.getStatus());
        assertNull(transfer.getCompletedAt());
    }

    @Test
    void markCompletedSetsStatusAndCompletionTimeOnce() {
        Transfer transfer = Transfer.createWalletTransfer(sender, recipient, 500);
        Instant now = Instant.now();

        transfer.markCompleted(now);

        assertEquals(TransferStatus.COMPLETED, transfer.getStatus());
        assertEquals(now, transfer.getCompletedAt());
        assertThrows(IllegalStateException.class, () -> transfer.markCompleted(Instant.now()));
    }

    @Test
    void factoryRejectsInvalidFinancialTerms() {
        assertThrows(IllegalArgumentException.class,
                () -> Transfer.createWalletTransfer(sender, sender, 100));
        assertThrows(IllegalArgumentException.class,
                () -> Transfer.createWalletTransfer(sender, recipient, 0));
        assertThrows(IllegalArgumentException.class,
                () -> Transfer.createWalletTransfer(sender, recipient, -1));
    }
}

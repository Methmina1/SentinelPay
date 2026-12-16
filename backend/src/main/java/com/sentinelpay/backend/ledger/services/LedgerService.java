
package com.sentinelpay.backend.ledger.services;

import com.sentinelpay.backend.ledger.dto.LedgerEntryResponse;
import com.sentinelpay.backend.ledger.entity.LedgerEntry;
import com.sentinelpay.backend.ledger.entity.LedgerTransaction;
import com.sentinelpay.backend.ledger.repository.LedgerPostingRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class LedgerService {

    private final LedgerPostingRepository repository;

    public LedgerService(LedgerPostingRepository repository) {
        this.repository = repository;
    }

    /*
     * 1. Create an original ledger posting.
     *
     * Creates:
     * - One ledger transaction
     * - One debit entry
     * - One credit entry
     *
     * Must participate in the transaction that completes
     * the associated transfer.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID postOriginalTransfer(
            UUID transferId,
            UUID senderAccountId,
            UUID recipientAccountId,
            long amountMinor
    ) {

        validateTransfer(
                transferId,
                senderAccountId,
                recipientAccountId,
                amountMinor
        );

        // Prevent an existing original posting.
        if (repository.findOriginalPostingIdByTransferId(transferId)
                .isPresent()) {

            throw new IllegalStateException(
                    "Original ledger posting already exists for this transfer"
            );
        }

        // Step 1: Create the parent ledger transaction.
        UUID ledgerTransactionId =
                repository.insertLedgerTransaction(
                        LedgerTransaction.original(transferId)
                );

        // Step 2: Record money leaving the sender.
        LedgerEntry debit = LedgerEntry.debit(
                ledgerTransactionId,
                senderAccountId,
                amountMinor
        );

        repository.insertLedgerEntry(debit);

        // Step 3: Record money entering the recipient.
        LedgerEntry credit = LedgerEntry.credit(
                ledgerTransactionId,
                recipientAccountId,
                amountMinor
        );

        repository.insertLedgerEntry(credit);

        return ledgerTransactionId;
    }


    /*
     * 2. Reverse a previously completed transfer.
     *
     * Does not edit or delete the original entries.
     * Creates a new posting with opposite amounts.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID postReversal(UUID transferId) {

        Objects.requireNonNull(
                transferId,
                "Transfer ID cannot be null"
        );

        // Find the original posting.
        UUID originalPostingId =
                repository.findOriginalPostingIdByTransferId(transferId)
                        .orElseThrow(() ->
                                new IllegalStateException(
                                        "Original ledger posting not found"
                                )
                        );

        // Retrieve all entries belonging to this transfer.
        List<LedgerPostingRepository.LedgerEntryRow> allEntries =
                repository.findEntriesByTransferId(transferId);

        // Keep only entries belonging to the original posting.
        List<LedgerPostingRepository.LedgerEntryRow> originalEntries =
                new ArrayList<>();

        for (LedgerPostingRepository.LedgerEntryRow entry : allEntries) {

            if (entry.ledgerTransactionId().equals(originalPostingId)) {
                originalEntries.add(entry);
            }
        }

        // A committed original posting must have exactly two entries.
        if (originalEntries.size() != 2) {
            throw new IllegalStateException(
                    "Original posting must contain exactly two entries"
            );
        }

        // If additional entries exist, a reversal has already been posted.
        if (allEntries.size() != originalEntries.size()) {
            throw new IllegalStateException(
                    "This transfer already has a reversal posting"
            );
        }

        // Validate the original entries are balanced.
        long total = Math.addExact(
                originalEntries.get(0).amountDeltaMinor(),
                originalEntries.get(1).amountDeltaMinor()
        );

        if (total != 0) {
            throw new IllegalStateException(
                    "Original ledger entries are not balanced"
            );
        }

        // Step 1: Create a reversal transaction.
        UUID reversalTransactionId =
                repository.insertLedgerTransaction(
                        LedgerTransaction.reversal(
                                transferId,
                                originalPostingId
                        )
                );

        // Step 2: Reverse each original entry.
        for (LedgerPostingRepository.LedgerEntryRow original
                : originalEntries) {

            long originalAmount = original.amountDeltaMinor();

            LedgerEntry reversalEntry;

            if (originalAmount < 0) {

                // Original debit becomes a credit.
                reversalEntry = LedgerEntry.credit(
                        reversalTransactionId,
                        original.accountId(),
                        Math.negateExact(originalAmount)
                );

            } else {

                // Original credit becomes a debit.
                reversalEntry = LedgerEntry.debit(
                        reversalTransactionId,
                        original.accountId(),
                        originalAmount
                );
            }

            repository.insertLedgerEntry(reversalEntry);
        }

        return reversalTransactionId;
    }


    /*
     * 3. Retrieve all ledger entries belonging to a transfer.
     */
    @Transactional(readOnly = true)
    public List<LedgerEntryResponse> getTransferHistory(
            UUID transferId
    ) {

        Objects.requireNonNull(transferId, "Transfer ID cannot be null");

        return repository.findEntriesByTransferId(transferId)
                .stream()
                .map(LedgerEntryResponse::from)
                .toList();
    }


    /*
     * 4. Retrieve an account's ledger history.
     *
     * limit  = Number of entries to retrieve.
     * offset = Number of entries to skip.
     */
    @Transactional(readOnly = true)
    public List<LedgerEntryResponse> getAccountHistory(
            UUID accountId,
            int limit,
            int offset
    ) {

        Objects.requireNonNull(accountId, "Account ID cannot be null");

        return repository.findEntriesByAccountId(
                        accountId,
                        limit,
                        offset
                )
                .stream()
                .map(LedgerEntryResponse::from)
                .toList();
    }


    /*
     * Private validation method.
     */
    private void validateTransfer(
            UUID transferId,
            UUID senderAccountId,
            UUID recipientAccountId,
            long amountMinor
    ) {

        Objects.requireNonNull(transferId, "Transfer ID cannot be null");
        Objects.requireNonNull(senderAccountId, "Sender cannot be null");
        Objects.requireNonNull(recipientAccountId, "Recipient cannot be null");

        if (senderAccountId.equals(recipientAccountId)) {
            throw new IllegalArgumentException(
                    "Sender and recipient cannot be the same account"
            );
        }

        if (amountMinor <= 0) {
            throw new IllegalArgumentException(
                    "Transfer amount must be positive"
            );
        }
    }
}

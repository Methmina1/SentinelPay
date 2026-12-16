
package com.sentinelpay.backend.ledger.dto;

import com.sentinelpay.backend.ledger.repository.LedgerPostingRepository;

import java.time.Instant;
import java.util.UUID;

public record LedgerEntryResponse(

        UUID id,

        UUID ledgerTransactionId,

        UUID accountId,

        long amountDeltaMinor,

        Instant createdAt

) {

    /*
     * Converts a repository result into an API response.
     */
    public static LedgerEntryResponse from(
            LedgerPostingRepository.LedgerEntryRow row
    ) {

        return new LedgerEntryResponse(
                row.id(),
                row.ledgerTransactionId(),
                row.accountId(),
                row.amountDeltaMinor(),
                row.createdAt()
        );
    }
}

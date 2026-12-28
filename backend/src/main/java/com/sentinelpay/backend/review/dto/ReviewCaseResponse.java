package com.sentinelpay.backend.review.dto;

import com.sentinelpay.backend.risk.entity.AccountHold;
import com.sentinelpay.backend.risk.entity.ReviewCase;
import com.sentinelpay.backend.risk.enums.AccountHoldStatus;
import com.sentinelpay.backend.risk.enums.ReviewCaseStatus;
import com.sentinelpay.backend.transfer.entity.Transfer;
import com.sentinelpay.backend.transfer.enums.TransferStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Read model for a review case. Excludes customer PII and account-owner details;
 * used by the queue, assignment and decision responses.
 */
public record ReviewCaseResponse(
        UUID caseId,
        UUID transferId,
        ReviewCaseStatus caseStatus,
        TransferStatus transferStatus,
        long amountMinor,
        String currencyCode,
        Instant createdAt,
        UUID assignedUserId,
        String resolutionNote,
        Instant resolvedAt,
        AccountHoldStatus holdStatus,
        Instant holdClosedAt,
        Instant transferCompletedAt
) {

    public static ReviewCaseResponse from(
            ReviewCase reviewCase,
            Transfer transfer,
            String currencyCode,
            AccountHold hold
    ) {
        return new ReviewCaseResponse(
                reviewCase.getId(),
                reviewCase.getTransferId(),
                reviewCase.getStatus(),
                transfer.getStatus(),
                transfer.getAmountMinor(),
                currencyCode,
                reviewCase.getCreatedAt(),
                reviewCase.getAssignedUserId(),
                reviewCase.getResolutionNote(),
                reviewCase.getResolvedAt(),
                hold == null ? null : hold.getStatus(),
                hold == null ? null : hold.getClosedAt(),
                transfer.getCompletedAt()
        );
    }
}

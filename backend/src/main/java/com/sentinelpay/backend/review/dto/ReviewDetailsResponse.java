package com.sentinelpay.backend.review.dto;

import com.sentinelpay.backend.risk.dto.RiskAssessmentResponse;
import com.sentinelpay.backend.risk.dto.RiskFactorResponse;
import com.sentinelpay.backend.risk.entity.AccountHold;
import com.sentinelpay.backend.risk.entity.ReviewCase;
import com.sentinelpay.backend.risk.entity.RiskAssessment;
import com.sentinelpay.backend.risk.entity.RiskFactor;
import com.sentinelpay.backend.risk.enums.AccountHoldStatus;
import com.sentinelpay.backend.transfer.entity.Transfer;
import com.sentinelpay.backend.transfer.enums.TransferKind;
import com.sentinelpay.backend.transfer.enums.TransferStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Full internal case view for an authorized analyst (reuses the internal risk DTOs). */
public record ReviewDetailsResponse(
        ReviewCaseResponse reviewCase,
        TransferDetails transfer,
        RiskAssessmentResponse latestAssessment,
        HoldDetails hold
) {

    public record TransferDetails(
            UUID id,
            UUID senderAccountId,
            UUID recipientAccountId,
            long amountMinor,
            String currencyCode,
            TransferKind transferKind,
            TransferStatus status,
            Instant createdAt,
            Instant completedAt
    ) {
        public static TransferDetails from(Transfer transfer, String currencyCode) {
            return new TransferDetails(
                    transfer.getId(),
                    transfer.getSenderAccountId(),
                    transfer.getRecipientAccountId(),
                    transfer.getAmountMinor(),
                    currencyCode,
                    transfer.getTransferKind(),
                    transfer.getStatus(),
                    transfer.getCreatedAt(),
                    transfer.getCompletedAt()
            );
        }
    }

    public record HoldDetails(
            UUID id,
            UUID transferId,
            AccountHoldStatus status,
            Instant createdAt,
            Instant closedAt
    ) {
        public static HoldDetails from(AccountHold hold) {
            return new HoldDetails(
                    hold.getId(),
                    hold.getTransferId(),
                    hold.getStatus(),
                    hold.getCreatedAt(),
                    hold.getClosedAt()
            );
        }
    }

    public static ReviewDetailsResponse from(
            ReviewCase reviewCase,
            Transfer transfer,
            String currencyCode,
            AccountHold hold,
            RiskAssessment assessment,
            List<RiskFactor> factors
    ) {
        RiskAssessmentResponse assessmentResponse = assessment == null
                ? null
                : RiskAssessmentResponse.from(
                        assessment,
                        factors.stream().map(RiskFactorResponse::from).toList()
                );
        return new ReviewDetailsResponse(
                ReviewCaseResponse.from(reviewCase, transfer, currencyCode, hold),
                TransferDetails.from(transfer, currencyCode),
                assessmentResponse,
                hold == null ? null : HoldDetails.from(hold)
        );
    }
}

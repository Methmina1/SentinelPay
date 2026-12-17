package com.sentinelpay.backend.transfer.dto;

import com.sentinelpay.backend.transfer.entity.Transfer;
import com.sentinelpay.backend.transfer.enums.TransferKind;
import com.sentinelpay.backend.transfer.enums.TransferStatus;

import java.time.Instant;
import java.util.UUID;

public record TransferResponse(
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
    public static TransferResponse from(Transfer transfer, String currencyCode) {
        return new TransferResponse(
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

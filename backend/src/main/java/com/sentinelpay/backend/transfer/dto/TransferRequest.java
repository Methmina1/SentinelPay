package com.sentinelpay.backend.transfer.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.util.UUID;

public record TransferRequest(
        @NotNull(message = "senderAccountId is required")
        UUID senderAccountId,

        @NotNull(message = "recipientAccountId is required")
        UUID recipientAccountId,

        @Positive(message = "amountMinor must be positive")
        long amountMinor
) {
}

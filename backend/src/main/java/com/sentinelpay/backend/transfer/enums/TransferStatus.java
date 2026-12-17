package com.sentinelpay.backend.transfer.enums;

public enum TransferStatus {
    REQUESTED,
    PENDING_VERIFICATION,
    PENDING_REVIEW,
    COMPLETED,
    REJECTED,
    BLOCKED,
    REVERSED
}

package com.sentinelpay.backend.risk.enums;

/**
 * Transfer statuses that count as previously processed historical activity.
 * REQUESTED, pending states, REJECTED and BLOCKED are deliberately excluded.
 */
public enum TransferHistoryStatus {
    COMPLETED,
    REVERSED
}

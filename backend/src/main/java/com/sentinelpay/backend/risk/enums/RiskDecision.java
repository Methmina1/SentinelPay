package com.sentinelpay.backend.risk.enums;

/**
 * Outcome of a rule-based risk evaluation. This is a risk decision, not a
 * transfer status: TransferService maps it to the final transfer status.
 */
public enum RiskDecision {
    ALLOW,
    STEP_UP,
    HOLD,
    BLOCK
}

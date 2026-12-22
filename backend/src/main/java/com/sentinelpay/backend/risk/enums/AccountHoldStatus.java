package com.sentinelpay.backend.risk.enums;

/** Lifecycle of an account hold. Only ACTIVE is created by this module. */
public enum AccountHoldStatus {
    ACTIVE,
    CAPTURED,
    RELEASED
}

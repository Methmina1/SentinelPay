package com.sentinelpay.backend.risk.enums;

/** Provenance of an assessment score. Only RULES_ONLY is produced by this module. */
public enum RiskScoringSource {
    RULES_ONLY,
    MODEL_AND_RULES
}

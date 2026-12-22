package com.sentinelpay.backend.risk.model;

import java.math.BigDecimal;

/** A triggered rule finding. Absence of a result means the rule did not trigger. */
public record RiskRuleResult(
        String factorCode,
        String explanation,
        BigDecimal importance
) {

    public RiskRuleResult {
        if (factorCode == null || factorCode.isBlank()) {
            throw new IllegalArgumentException("Factor code is required");
        }
        if (explanation == null || explanation.isBlank()) {
            throw new IllegalArgumentException("Explanation is required");
        }
        if (importance == null || importance.signum() < 0) {
            throw new IllegalArgumentException("Importance must be non-negative");
        }
    }
}

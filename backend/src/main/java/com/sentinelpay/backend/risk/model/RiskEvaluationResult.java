package com.sentinelpay.backend.risk.model;

import com.sentinelpay.backend.risk.enums.RiskDecision;

import java.math.BigDecimal;
import java.util.List;

/** Immutable result of a complete risk evaluation, ready for persistence. */
public record RiskEvaluationResult(
        BigDecimal score,
        RiskDecision decision,
        List<RankedFactor> factors
) {

    /** A single explainable factor with its deterministic rank. */
    public record RankedFactor(
            int rank,
            String factorCode,
            String explanation,
            BigDecimal importance
    ) {
    }

    public RiskEvaluationResult {
        if (score == null || decision == null) {
            throw new IllegalArgumentException("Score and decision are required");
        }
        factors = List.copyOf(factors);
    }
}

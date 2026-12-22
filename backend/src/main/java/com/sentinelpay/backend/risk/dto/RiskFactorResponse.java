package com.sentinelpay.backend.risk.dto;

import com.sentinelpay.backend.risk.entity.RiskFactor;
import com.sentinelpay.backend.risk.enums.RiskFactorType;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Internal read model for authorized backend services. Not returned by any
 * customer-facing endpoint.
 */
public record RiskFactorResponse(
        UUID id,
        int factorRank,
        RiskFactorType factorType,
        String factorCode,
        String explanation,
        BigDecimal importance
) {

    public static RiskFactorResponse from(RiskFactor factor) {
        return new RiskFactorResponse(
                factor.getId(),
                factor.getFactorRank(),
                factor.getFactorType(),
                factor.getFactorCode(),
                factor.getExplanation(),
                factor.getImportance()
        );
    }
}

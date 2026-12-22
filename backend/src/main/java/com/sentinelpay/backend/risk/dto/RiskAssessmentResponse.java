package com.sentinelpay.backend.risk.dto;

import com.sentinelpay.backend.risk.entity.RiskAssessment;
import com.sentinelpay.backend.risk.enums.RiskDecision;
import com.sentinelpay.backend.risk.enums.RiskScoringSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Internal read model for authorized backend services. Not returned by any
 * customer-facing endpoint.
 */
public record RiskAssessmentResponse(
        UUID id,
        UUID transferId,
        BigDecimal score,
        RiskScoringSource scoringSource,
        String modelVersion,
        RiskDecision decision,
        Instant assessedAt,
        List<RiskFactorResponse> factors
) {

    public static RiskAssessmentResponse from(
            RiskAssessment assessment,
            List<RiskFactorResponse> factors
    ) {
        return new RiskAssessmentResponse(
                assessment.getId(),
                assessment.getTransferId(),
                assessment.getScore(),
                assessment.getScoringSource(),
                assessment.getModelVersion(),
                assessment.getDecision(),
                assessment.getAssessedAt(),
                List.copyOf(factors)
        );
    }
}

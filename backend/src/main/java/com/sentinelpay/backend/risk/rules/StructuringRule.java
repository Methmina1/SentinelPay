package com.sentinelpay.backend.risk.rules;

import com.sentinelpay.backend.risk.config.RiskProperties;
import com.sentinelpay.backend.risk.model.RiskFeatureSnapshot;
import com.sentinelpay.backend.risk.model.RiskRuleResult;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Detects repeated transfers positioned just below the configured large-transfer
 * threshold. The lower band bound is inclusive, the reference threshold exclusive.
 */
@Component
public class StructuringRule implements RiskRule {

    public static final String FACTOR_CODE = "REPEATED_NEAR_THRESHOLD_TRANSFERS";

    private final RiskProperties properties;

    public StructuringRule(RiskProperties properties) {
        this.properties = properties;
    }

    @Override
    public Optional<RiskRuleResult> evaluate(RiskFeatureSnapshot snapshot) {
        Long lower = snapshot.structuringLowerMinor();
        Long upper = snapshot.structuringUpperMinor();
        if (lower == null || upper == null) {
            // No threshold is configured for this currency; skip this rule only.
            return Optional.empty();
        }

        long amount = snapshot.amountMinor();
        boolean currentInBand = amount >= lower && amount < upper;
        long qualifying = Math.addExact(
                snapshot.nearThresholdPriorCount(),
                currentInBand ? 1L : 0L
        );
        if (qualifying < properties.getStructuring().getMinCount()) {
            return Optional.empty();
        }

        return Optional.of(new RiskRuleResult(
                FACTOR_CODE,
                "Multiple transfers were made just below the configured transaction threshold within a short period.",
                properties.getWeights().getStructuring()
        ));
    }
}

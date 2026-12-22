package com.sentinelpay.backend.risk.rules;

import com.sentinelpay.backend.risk.config.RiskProperties;
import com.sentinelpay.backend.risk.model.RiskFeatureSnapshot;
import com.sentinelpay.backend.risk.model.RiskRuleResult;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;

/**
 * Detects a transfer that consumes a high proportion of the pre-transfer
 * available balance. Uses BigDecimal and never divides by zero.
 */
@Component
public class RapidDrainRule implements RiskRule {

    public static final String FACTOR_CODE = "RAPID_ACCOUNT_DRAIN";

    private final RiskProperties properties;

    public RapidDrainRule(RiskProperties properties) {
        this.properties = properties;
    }

    @Override
    public Optional<RiskRuleResult> evaluate(RiskFeatureSnapshot snapshot) {
        long available = snapshot.availableBalanceMinor();
        if (available <= 0) {
            return Optional.empty();
        }

        BigDecimal ratio = BigDecimal.valueOf(snapshot.amountMinor())
                .divide(BigDecimal.valueOf(available), 8, RoundingMode.HALF_UP);
        if (ratio.compareTo(properties.getRapidDrain().getRatio()) < 0) {
            return Optional.empty();
        }

        return Optional.of(new RiskRuleResult(
                FACTOR_CODE,
                "Transfer consumes a high percentage of the sender's available wallet balance.",
                properties.getWeights().getRapidDrain()
        ));
    }
}

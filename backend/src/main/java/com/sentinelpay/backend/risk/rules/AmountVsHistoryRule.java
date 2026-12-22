package com.sentinelpay.backend.risk.rules;

import com.sentinelpay.backend.risk.config.RiskProperties;
import com.sentinelpay.backend.risk.model.RiskFeatureSnapshot;
import com.sentinelpay.backend.risk.model.RiskRuleResult;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * Triggers when the current amount exceeds a configurable multiple of the
 * sender's own historical average. Skips new users with insufficient history.
 */
@Component
public class AmountVsHistoryRule implements RiskRule {

    public static final String FACTOR_CODE = "AMOUNT_ABOVE_HISTORY";

    private final RiskProperties properties;

    public AmountVsHistoryRule(RiskProperties properties) {
        this.properties = properties;
    }

    @Override
    public Optional<RiskRuleResult> evaluate(RiskFeatureSnapshot snapshot) {
        var config = properties.getHistory();
        if (snapshot.historicalOutgoingCount() < config.getMinSamples()) {
            return Optional.empty();
        }

        BigDecimal average = snapshot.historicalAverageAmountMinor();
        if (average == null || average.signum() <= 0) {
            return Optional.empty();
        }

        BigDecimal threshold = average.multiply(config.getAmountMultiplier());
        BigDecimal current = BigDecimal.valueOf(snapshot.amountMinor());
        if (current.compareTo(threshold) <= 0) {
            return Optional.empty();
        }

        String explanation = "Current transfer amount " + current.toPlainString()
                + " minor units is significantly higher than the sender's historical average transaction amount of "
                + average.stripTrailingZeros().toPlainString()
                + " minor units (" + config.getAmountMultiplier().toPlainString() + "x configured threshold).";
        return Optional.of(new RiskRuleResult(
                FACTOR_CODE,
                explanation,
                properties.getWeights().getAmountVsHistory()
        ));
    }
}

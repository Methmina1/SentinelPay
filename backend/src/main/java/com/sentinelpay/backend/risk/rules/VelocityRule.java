package com.sentinelpay.backend.risk.rules;

import com.sentinelpay.backend.risk.config.RiskProperties;
import com.sentinelpay.backend.risk.model.RiskFeatureSnapshot;
import com.sentinelpay.backend.risk.model.RiskRuleResult;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Detects excessive transfer frequency or cumulative outgoing volume in the
 * configured short windows. The current transfer is included in both counts
 * and in the one-hour amount total.
 */
@Component
public class VelocityRule implements RiskRule {

    public static final String FACTOR_CODE = "HIGH_TRANSFER_VELOCITY";

    private final RiskProperties properties;

    public VelocityRule(RiskProperties properties) {
        this.properties = properties;
    }

    @Override
    public Optional<RiskRuleResult> evaluate(RiskFeatureSnapshot snapshot) {
        var config = properties.getVelocity();

        long transfers5m = Math.addExact(snapshot.outgoingCount5m(), 1L);
        long transfers1h = Math.addExact(snapshot.outgoingCount1h(), 1L);
        long amount1h = Math.addExact(snapshot.outgoingAmount1hMinor(), snapshot.amountMinor());

        boolean exceeded = transfers5m > config.getMaxTransfersWindow1()
                || transfers1h > config.getMaxTransfersWindow2()
                || amount1h > config.getTotalAmountWindow2Minor();
        if (!exceeded) {
            return Optional.empty();
        }

        return Optional.of(new RiskRuleResult(
                FACTOR_CODE,
                "Sender exceeded the configured transfer frequency or amount limit within the monitoring window.",
                properties.getWeights().getVelocity()
        ));
    }
}

package com.sentinelpay.backend.risk.rules;

import com.sentinelpay.backend.risk.config.RiskProperties;
import com.sentinelpay.backend.risk.model.RiskFeatureSnapshot;
import com.sentinelpay.backend.risk.model.RiskRuleResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Detects a large first-time transfer to a recipient. The threshold is
 * currency-specific; an unconfigured currency is reported and this
 * threshold-dependent rule is skipped rather than borrowing another
 * currency's limit.
 */
@Component
public class NewRecipientLargeAmountRule implements RiskRule {

    public static final String FACTOR_CODE = "NEW_RECIPIENT_LARGE_AMOUNT";

    private static final Logger log = LoggerFactory.getLogger(NewRecipientLargeAmountRule.class);

    private final RiskProperties properties;
    private final ConcurrentMap<String, Boolean> warnedCurrencies = new ConcurrentHashMap<>();

    public NewRecipientLargeAmountRule(RiskProperties properties) {
        this.properties = properties;
    }

    @Override
    public Optional<RiskRuleResult> evaluate(RiskFeatureSnapshot snapshot) {
        Long threshold = properties.getNewRecipient().thresholdFor(snapshot.currencyCode());
        if (threshold == null) {
            if (warnedCurrencies.putIfAbsent(snapshot.currencyCode(), Boolean.TRUE) == null) {
                log.warn("No large-transfer threshold configured for currency {}; "
                        + "skipping threshold-dependent rule {}", snapshot.currencyCode(), FACTOR_CODE);
            }
            return Optional.empty();
        }
        if (snapshot.recipientSeenBefore()) {
            return Optional.empty();
        }
        if (snapshot.amountMinor() < threshold) {
            return Optional.empty();
        }

        return Optional.of(new RiskRuleResult(
                FACTOR_CODE,
                "Large transfer initiated to a recipient without previous successful transfer history.",
                properties.getWeights().getNewRecipientLargeAmount()
        ));
    }
}

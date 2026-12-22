package com.sentinelpay.backend.risk.rules;

import com.sentinelpay.backend.risk.model.RiskFeatureSnapshot;
import com.sentinelpay.backend.risk.model.RiskRuleResult;

import java.util.Optional;

/** A stateless, independently testable fraud detection rule. */
public interface RiskRule {

    /** @return the finding when the rule triggers, otherwise {@link Optional#empty()}. */
    Optional<RiskRuleResult> evaluate(RiskFeatureSnapshot snapshot);
}

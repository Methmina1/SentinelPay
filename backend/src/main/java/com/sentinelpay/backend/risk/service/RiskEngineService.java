package com.sentinelpay.backend.risk.service;

import com.sentinelpay.backend.risk.config.RiskProperties;
import com.sentinelpay.backend.risk.enums.RiskDecision;
import com.sentinelpay.backend.risk.model.RiskEvaluationResult;
import com.sentinelpay.backend.risk.model.RiskFeatureSnapshot;
import com.sentinelpay.backend.risk.model.RiskRuleResult;
import com.sentinelpay.backend.risk.rules.RiskRule;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Pure, deterministic score aggregation and decision mapping. This service
 * performs no I/O: it can be unit-tested without Spring or PostgreSQL.
 *
 * <p>The score is a heuristic sum of configured rule weights capped at 1.0.
 * It is NOT a calibrated probability of fraud.</p>
 */
@Service
public class RiskEngineService {

    private static final int SCORE_SCALE = 4;

    private final List<RiskRule> rules;
    private final RiskProperties properties;

    public RiskEngineService(List<RiskRule> rules, RiskProperties properties) {
        this.rules = List.copyOf(Objects.requireNonNull(rules, "Rules are required"));
        this.properties = Objects.requireNonNull(properties, "Risk properties are required");
    }

    public RiskEvaluationResult evaluate(RiskFeatureSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "Feature snapshot is required");

        List<RiskRuleResult> triggered = new ArrayList<>();
        for (RiskRule rule : rules) {
            rule.evaluate(snapshot).ifPresent(triggered::add);
        }

        BigDecimal total = triggered.stream()
                .map(RiskRuleResult::importance)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal score = total.min(BigDecimal.ONE)
                .setScale(SCORE_SCALE, RoundingMode.HALF_UP);

        List<RiskEvaluationResult.RankedFactor> factors = new ArrayList<>();
        List<RiskRuleResult> ordered = triggered.stream()
                .sorted(Comparator.comparing(RiskRuleResult::importance).reversed()
                        .thenComparing(RiskRuleResult::factorCode))
                .toList();
        for (int i = 0; i < ordered.size(); i++) {
            RiskRuleResult result = ordered.get(i);
            factors.add(new RiskEvaluationResult.RankedFactor(
                    i + 1,
                    result.factorCode(),
                    result.explanation(),
                    result.importance()
            ));
        }

        return new RiskEvaluationResult(score, decide(score), factors);
    }

    /** Inclusive lower-bound mapping: [0, stepUp), [stepUp, hold), [hold, block), [block, 1]. */
    public RiskDecision decide(BigDecimal score) {
        Objects.requireNonNull(score, "Score is required");
        var thresholds = properties.getDecision();
        if (score.compareTo(thresholds.getStepUp()) < 0) {
            return RiskDecision.ALLOW;
        }
        if (score.compareTo(thresholds.getHold()) < 0) {
            return RiskDecision.STEP_UP;
        }
        if (score.compareTo(thresholds.getBlock()) < 0) {
            return RiskDecision.HOLD;
        }
        return RiskDecision.BLOCK;
    }
}

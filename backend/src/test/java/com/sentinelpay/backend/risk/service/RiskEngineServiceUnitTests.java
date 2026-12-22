package com.sentinelpay.backend.risk.service;

import com.sentinelpay.backend.risk.config.RiskProperties;
import com.sentinelpay.backend.risk.enums.RiskDecision;
import com.sentinelpay.backend.risk.model.RiskEvaluationResult;
import com.sentinelpay.backend.risk.model.RiskFeatureSnapshot;
import com.sentinelpay.backend.risk.model.RiskRuleResult;
import com.sentinelpay.backend.risk.rules.RiskRule;
import com.sentinelpay.backend.transfer.enums.TransferKind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure JUnit 5 tests for score aggregation, factor ranking and decision mapping.
 * Rules are supplied as in-test stubs so this class is independent of the
 * individual rule implementations, Spring and PostgreSQL.
 */
class RiskEngineServiceUnitTests {

    private static final UUID TRANSFER_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID SENDER_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID RECIPIENT_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

    private RiskProperties properties;
    private RiskFeatureSnapshot snapshot;

    @BeforeEach
    void setUp() {
        properties = new RiskProperties();

        var decision = properties.getDecision();
        decision.setStepUp(new BigDecimal("0.25"));
        decision.setHold(new BigDecimal("0.50"));
        decision.setBlock(new BigDecimal("0.80"));

        var weights = properties.getWeights();
        weights.setAmountVsHistory(new BigDecimal("0.25"));
        weights.setVelocity(new BigDecimal("0.30"));
        weights.setNewRecipientLargeAmount(new BigDecimal("0.30"));
        weights.setRapidDrain(new BigDecimal("0.25"));
        weights.setStructuring(new BigDecimal("0.35"));

        var history = properties.getHistory();
        history.setLookback(Duration.ofDays(30));
        history.setMinSamples(5);
        history.setAmountMultiplier(new BigDecimal("3.0"));

        var velocity = properties.getVelocity();
        velocity.setWindow1(Duration.ofMinutes(5));
        velocity.setMaxTransfersWindow1(3);
        velocity.setWindow2(Duration.ofMinutes(60));
        velocity.setMaxTransfersWindow2(8);
        velocity.setTotalAmountWindow2Minor(10_000_000L);

        properties.getNewRecipient().setLargeTransferThresholdMinor(Map.of("LKR", 5_000_000L));
        properties.getRapidDrain().setRatio(new BigDecimal("0.80"));

        var structuring = properties.getStructuring();
        structuring.setWindow(Duration.ofMinutes(60));
        structuring.setLowerRatio(new BigDecimal("0.90"));
        structuring.setMinCount(3);

        snapshot = new RiskFeatureSnapshot(
                TRANSFER_ID, SENDER_ID, RECIPIENT_ID,
                1_000L, "LKR", TransferKind.WALLET_TRANSFER, NOW,
                0L, 0L, 0L, 0L, BigDecimal.ZERO, 10_000_000L,
                false, 0L, 12, null, null, 0L);
    }

    // ------------------------------------------------------------------
    // F. Decision boundaries (inclusive lower bounds, scale 4, score in [0, 1])
    // ------------------------------------------------------------------

    @Test
    void fDecisionBoundariesAreInclusiveLowerBoundsWithScaleFourScoresInUnitInterval() {
        var engine = new RiskEngineService(List.of(), properties);

        assertDecisionBoundary(engine, "0.0000", RiskDecision.ALLOW);
        assertDecisionBoundary(engine, "0.2499", RiskDecision.ALLOW);
        assertDecisionBoundary(engine, "0.2500", RiskDecision.STEP_UP);
        assertDecisionBoundary(engine, "0.4999", RiskDecision.STEP_UP);
        assertDecisionBoundary(engine, "0.5000", RiskDecision.HOLD);
        assertDecisionBoundary(engine, "0.7999", RiskDecision.HOLD);
        assertDecisionBoundary(engine, "0.8000", RiskDecision.BLOCK);
        assertDecisionBoundary(engine, "1.0000", RiskDecision.BLOCK);
    }

    // ------------------------------------------------------------------
    // G. Score aggregation and deterministic factor ranking
    // ------------------------------------------------------------------

    @Test
    void g1NoRulesProduceZeroScoreAllowAndNoFactors() {
        var engine = new RiskEngineService(List.of(), properties);

        RiskEvaluationResult result = engine.evaluate(snapshot);

        assertEquals(new BigDecimal("0.0000"), result.score());
        assertEquals(RiskDecision.ALLOW, result.decision());
        assertTrue(result.factors().isEmpty());
        assertScoreScaleAndRange(result.score());
    }

    @Test
    void g2OneRuleAtStepUpWeightProducesStepUpWithSingleFactor() {
        var engine = new RiskEngineService(List.of(stubRule("STUB_FACTOR", "0.25")), properties);

        RiskEvaluationResult result = engine.evaluate(snapshot);

        assertEquals(new BigDecimal("0.2500"), result.score());
        assertEquals(RiskDecision.STEP_UP, result.decision());
        assertEquals(1, result.factors().size());
        var factor = result.factors().getFirst();
        assertEquals(1, factor.rank());
        assertEquals("STUB_FACTOR", factor.factorCode());
        assertEquals(new BigDecimal("0.25"), factor.importance());
        assertFalse(factor.explanation().isBlank());
        assertScoreScaleAndRange(result.score());
    }

    @Test
    void g3VelocityPlusNewRecipientReachHoldWithTwoDistinctRanks() {
        var engine = new RiskEngineService(List.of(
                stubRule("HIGH_TRANSFER_VELOCITY", "0.30"),
                stubRule("NEW_RECIPIENT_LARGE_AMOUNT", "0.30")), properties);

        RiskEvaluationResult result = engine.evaluate(snapshot);

        assertEquals(new BigDecimal("0.6000"), result.score());
        assertEquals(RiskDecision.HOLD, result.decision());
        assertEquals(2, result.factors().size());
        assertUniqueSequentialRanks(result);
        assertEquals(List.of("HIGH_TRANSFER_VELOCITY", "NEW_RECIPIENT_LARGE_AMOUNT"),
                result.factors().stream().map(RiskEvaluationResult.RankedFactor::factorCode).toList());
        assertEquals(new BigDecimal("0.30"), result.factors().get(0).importance());
        assertEquals(new BigDecimal("0.30"), result.factors().get(1).importance());
        assertScoreScaleAndRange(result.score());
    }

    @Test
    void g4ThreeRulesSumToBlockWithThreeFactors() {
        var engine = new RiskEngineService(List.of(
                stubRule("HIGH_TRANSFER_VELOCITY", "0.30"),
                stubRule("NEW_RECIPIENT_LARGE_AMOUNT", "0.30"),
                stubRule("RAPID_ACCOUNT_DRAIN", "0.25")), properties);

        RiskEvaluationResult result = engine.evaluate(snapshot);

        assertEquals(new BigDecimal("0.8500"), result.score());
        assertEquals(RiskDecision.BLOCK, result.decision());
        assertEquals(3, result.factors().size());
        assertUniqueSequentialRanks(result);
        assertScoreScaleAndRange(result.score());
    }

    @Test
    void g5SumAboveOneIsCappedAtOnePointZeroZeroZeroZero() {
        var engine = new RiskEngineService(List.of(
                stubRule("STUB_A", "0.60"),
                stubRule("STUB_B", "0.55"),
                stubRule("STUB_C", "0.10")), properties);

        RiskEvaluationResult result = engine.evaluate(snapshot);

        assertEquals(new BigDecimal("1.0000"), result.score());
        assertEquals(RiskDecision.BLOCK, result.decision());
        assertEquals(3, result.factors().size());
        assertUniqueSequentialRanks(result);
        assertEquals(List.of("STUB_A", "STUB_B", "STUB_C"),
                result.factors().stream().map(RiskEvaluationResult.RankedFactor::factorCode).toList());
        assertScoreScaleAndRange(result.score());
    }

    @Test
    void g6FactorsAreDeterministicallyOrderedByImportanceThenFactorCode() {
        List<RiskRule> rules = List.of(
                stubRule("Z_LOW", "0.10"),
                stubRule("C_HIGH_B", "0.40"),
                stubRule("A_HIGH_A", "0.40"),
                stubRule("M_MID", "0.25"),
                stubRule("E_HIGH_C", "0.40"));

        RiskEvaluationResult result = new RiskEngineService(rules, properties).evaluate(snapshot);
        RiskEvaluationResult reversed = new RiskEngineService(
                rules.reversed(), properties).evaluate(snapshot);

        assertEquals(List.of("A_HIGH_A", "C_HIGH_B", "E_HIGH_C", "M_MID", "Z_LOW"),
                result.factors().stream().map(RiskEvaluationResult.RankedFactor::factorCode).toList());
        assertEquals(List.of(new BigDecimal("0.40"), new BigDecimal("0.40"), new BigDecimal("0.40"),
                        new BigDecimal("0.25"), new BigDecimal("0.10")),
                result.factors().stream().map(RiskEvaluationResult.RankedFactor::importance).toList());
        assertUniqueSequentialRanks(result);
        assertEquals(result.factors(), reversed.factors(), "rule evaluation order must not affect ranking");
        assertEquals(new BigDecimal("1.0000"), result.score());
        assertEquals(RiskDecision.BLOCK, result.decision());
        assertScoreScaleAndRange(result.score());
    }

    private void assertDecisionBoundary(RiskEngineService engine, String scoreText, RiskDecision expected) {
        BigDecimal score = new BigDecimal(scoreText);
        assertEquals(expected, engine.decide(score));

        RiskEngineService withStub = new RiskEngineService(
                List.of(stubRule("BOUNDARY_FACTOR", scoreText)), properties);
        RiskEvaluationResult result = withStub.evaluate(snapshot);
        assertEquals(score, result.score());
        assertEquals(expected, result.decision());
        assertScoreScaleAndRange(result.score());
    }

    private static void assertScoreScaleAndRange(BigDecimal score) {
        assertEquals(4, score.scale(), "score must have scale 4");
        assertTrue(score.compareTo(BigDecimal.ZERO) >= 0, "score must be >= 0");
        assertTrue(score.compareTo(BigDecimal.ONE) <= 0, "score must be <= 1");
    }

    private static void assertUniqueSequentialRanks(RiskEvaluationResult result) {
        var ranks = new HashSet<Integer>();
        for (int i = 0; i < result.factors().size(); i++) {
            assertTrue(ranks.add(result.factors().get(i).rank()), "factor ranks must be unique");
            assertEquals(i + 1, result.factors().get(i).rank(), "ranks must run 1..n in order");
        }
    }

    private static RiskRule stubRule(String factorCode, String importance) {
        return snapshot -> Optional.of(new RiskRuleResult(
                factorCode, "Stub finding for " + factorCode, new BigDecimal(importance)));
    }
}

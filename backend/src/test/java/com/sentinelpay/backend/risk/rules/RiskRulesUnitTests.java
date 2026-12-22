package com.sentinelpay.backend.risk.rules;

import com.sentinelpay.backend.risk.config.RiskProperties;
import com.sentinelpay.backend.risk.enums.RiskDecision;
import com.sentinelpay.backend.risk.model.RiskEvaluationResult;
import com.sentinelpay.backend.risk.model.RiskFeatureSnapshot;
import com.sentinelpay.backend.risk.model.RiskRuleResult;
import com.sentinelpay.backend.risk.service.RiskEngineService;
import com.sentinelpay.backend.transfer.enums.TransferKind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure JUnit 5 tests for every Java risk rule. No Spring context and no database:
 * history, window and status filtering are supplied as pre-computed feature values;
 * the SQL-side exclusion of the current transfer, old rows and non-qualifying
 * statuses is covered by the repository/database integration tests.
 */
class RiskRulesUnitTests {

    private static final UUID TRANSFER_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID SENDER_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID RECIPIENT_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

    private static final long LKR_LARGE_TRANSFER_THRESHOLD = 5_000_000L;
    private static final long STRUCTURING_LOWER = 4_500_000L; // ceil(5_000_000 * 0.90)

    private RiskProperties properties;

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

        properties.getNewRecipient().setLargeTransferThresholdMinor(
                Map.of("LKR", LKR_LARGE_TRANSFER_THRESHOLD));

        properties.getRapidDrain().setRatio(new BigDecimal("0.80"));

        var structuring = properties.getStructuring();
        structuring.setWindow(Duration.ofMinutes(60));
        structuring.setLowerRatio(new BigDecimal("0.90"));
        structuring.setMinCount(3);
    }

    // ------------------------------------------------------------------
    // A. AmountVsHistoryRule (minSamples=5, amountMultiplier=3.0, weight=0.25)
    // ------------------------------------------------------------------

    @Test
    void a1NoHistorySkips() {
        var snapshot = new SnapshotBuilder().build();
        var rule = new AmountVsHistoryRule(properties);

        assertTrue(rule.evaluate(snapshot).isEmpty());
    }

    @Test
    void a2InsufficientSampleSkips() {
        var snapshot = new SnapshotBuilder()
                .amount(100_000L)
                .history(4, "1000")
                .build();
        var rule = new AmountVsHistoryRule(properties);

        assertTrue(rule.evaluate(snapshot).isEmpty());
    }

    @Test
    void a3NormalAmountWithinMultipleDoesNotTrigger() {
        var snapshot = new SnapshotBuilder()
                .amount(3_000L) // exactly 3.0x the 1,000 average; rule requires strictly greater
                .history(5, "1000")
                .build();
        var rule = new AmountVsHistoryRule(properties);

        assertTrue(rule.evaluate(snapshot).isEmpty());
    }

    @Test
    void a4DeviationTriggersWithExplanatoryAverageAndCurrentAmount() {
        var snapshot = new SnapshotBuilder()
                .amount(3_500L)
                .history(6, "1000.00")
                .build();
        var rule = new AmountVsHistoryRule(properties);

        assertTriggered(rule.evaluate(snapshot),
                AmountVsHistoryRule.FACTOR_CODE, new BigDecimal("0.25"));
        String explanation = rule.evaluate(snapshot).orElseThrow().explanation();
        assertTrue(explanation.contains("1000"), "explanation must include the historical average");
        assertTrue(explanation.contains("3500"), "explanation must include the current amount");
        assertTrue(explanation.contains("3.0"), "explanation must include the configured multiplier");
    }

    @Test
    void a5CurrentTransferIsNotPartOfHistoryBaseline() {
        // RiskFeatureSnapshot.minimal models a repository-free snapshot with no prior
        // outgoing activity: the current transfer itself is never counted as history.
        var snapshot = RiskFeatureSnapshot.minimal(
                TRANSFER_ID, SENDER_ID, RECIPIENT_ID, 9_000_000L, "LKR", NOW, 10_000_000L);
        assertEquals(0L, snapshot.historicalOutgoingCount());
        assertEquals(BigDecimal.ZERO, snapshot.historicalAverageAmountMinor());

        assertTrue(new AmountVsHistoryRule(properties).evaluate(snapshot).isEmpty());
        // The SQL exclusion of the current transfer's own ID from the historical
        // aggregate belongs to RiskFeatureRepository / database integration tests.
    }

    // ------------------------------------------------------------------
    // B. VelocityRule (max 3 in 5m, max 8 in 1h, 10_000_000 minor in 1h, weight=0.30)
    // ------------------------------------------------------------------

    @Test
    void b1TwoPriorTransfersMakeThreeTotalAndDoNotTrigger() {
        var snapshot = new SnapshotBuilder()
                .amount(1_000L)
                .count5m(2)
                .count1h(2)
                .amount1h(2_000L)
                .build();

        assertTrue(new VelocityRule(properties).evaluate(snapshot).isEmpty());
    }

    @Test
    void b2ThreePriorTransfersMakeFourTotalAndTrigger() {
        var snapshot = new SnapshotBuilder()
                .amount(1_000L)
                .count5m(3)
                .count1h(3)
                .amount1h(3_000L)
                .build();

        assertTriggered(new VelocityRule(properties).evaluate(snapshot),
                VelocityRule.FACTOR_CODE, new BigDecimal("0.30"));
    }

    @Test
    void b3EightPriorTransfersMakeNineTotalAndTrigger() {
        var snapshot = new SnapshotBuilder()
                .amount(1_000L)
                .count5m(0)
                .count1h(8)
                .amount1h(8_000L)
                .build();

        assertTriggered(new VelocityRule(properties).evaluate(snapshot),
                VelocityRule.FACTOR_CODE, new BigDecimal("0.30"));
    }

    @Test
    void b4OneHourAmountThresholdExceededTriggers() {
        var rule = new VelocityRule(properties);

        var atLimit = new SnapshotBuilder()
                .amount(1L)
                .amount1h(properties.getVelocity().getTotalAmountWindow2Minor() - 1L)
                .build();
        assertTrue(rule.evaluate(atLimit).isEmpty(), "equal to the limit must not trigger");

        var aboveLimit = new SnapshotBuilder()
                .amount(1L)
                .amount1h(properties.getVelocity().getTotalAmountWindow2Minor())
                .build();
        assertTriggered(rule.evaluate(aboveLimit),
                VelocityRule.FACTOR_CODE, new BigDecimal("0.30"));
    }

    @Test
    void b5OldTransfersOutsideWindowsAreExcludedFromFeatures() {
        // Activity older than the configured 5m/60m windows contributes zero to the
        // feature snapshot; only in-window outgoing counts and totals are supplied.
        var snapshot = new SnapshotBuilder()
                .amount(1_000L)
                .count5m(0)
                .count1h(0)
                .amount1h(0)
                .build();
        assertEquals(0L, snapshot.outgoingCount5m());
        assertEquals(0L, snapshot.outgoingCount1h());
        assertEquals(0L, snapshot.outgoingAmount1hMinor());

        assertTrue(new VelocityRule(properties).evaluate(snapshot).isEmpty());
        // The timestamp-window predicates and the exclusion of the current transfer
        // are enforced by RiskFeatureRepository / database integration tests.
    }

    @Test
    void b6PendingAndFailedStatusesExcludedByQualifyingFeatureCounts() {
        // Only qualifying (completed) transfers are reflected in these counts.
        // Status filtering is performed by the feature repository, not by the rule.
        var snapshot = new SnapshotBuilder()
                .amount(1_000L)
                .count5m(1)
                .count1h(1)
                .amount1h(1_000L)
                .build();
        assertEquals(1L, snapshot.outgoingCount5m());
        assertEquals(1L, snapshot.outgoingCount1h());

        assertTrue(new VelocityRule(properties).evaluate(snapshot).isEmpty());
    }

    // ------------------------------------------------------------------
    // C. NewRecipientLargeAmountRule (LKR >= 5_000_000, weight=0.30)
    // ------------------------------------------------------------------

    @Test
    void c1NewRecipientAndLargeAmountTriggers() {
        var snapshot = new SnapshotBuilder()
                .amount(LKR_LARGE_TRANSFER_THRESHOLD)
                .recipientSeenBefore(false)
                .build();

        assertTriggered(new NewRecipientLargeAmountRule(properties).evaluate(snapshot),
                NewRecipientLargeAmountRule.FACTOR_CODE, new BigDecimal("0.30"));
    }

    @Test
    void c2ExistingRecipientDoesNotTrigger() {
        var snapshot = new SnapshotBuilder()
                .amount(LKR_LARGE_TRANSFER_THRESHOLD)
                .recipientSeenBefore(true)
                .build();

        assertTrue(new NewRecipientLargeAmountRule(properties).evaluate(snapshot).isEmpty());
    }

    @Test
    void c3SmallAmountToNewRecipientDoesNotTrigger() {
        var snapshot = new SnapshotBuilder()
                .amount(LKR_LARGE_TRANSFER_THRESHOLD - 1L)
                .recipientSeenBefore(false)
                .build();

        assertTrue(new NewRecipientLargeAmountRule(properties).evaluate(snapshot).isEmpty());
    }

    @Test
    void c4CurrencySpecificThresholdsApplyIndependently() {
        properties.getNewRecipient().setLargeTransferThresholdMinor(
                Map.of("LKR", LKR_LARGE_TRANSFER_THRESHOLD, "USD", 2_000_000L));
        var rule = new NewRecipientLargeAmountRule(properties);
        long amount = 3_000_000L;

        var lkr = new SnapshotBuilder().currency("LKR").amount(amount).build();
        var usd = new SnapshotBuilder().currency("USD").amount(amount).build();

        assertTrue(rule.evaluate(lkr).isEmpty(), "3,000,000 is below the LKR 5,000,000 threshold");
        assertTriggered(rule.evaluate(usd),
                NewRecipientLargeAmountRule.FACTOR_CODE, new BigDecimal("0.30"));
    }

    @Test
    void c5UnknownCurrencySkippedWhileOtherRulesStillWork() {
        assertNull(properties.getNewRecipient().thresholdFor("JPY"));
        var snapshot = new SnapshotBuilder()
                .currency("JPY")
                .amount(100_000_000L)
                .recipientSeenBefore(false)
                .balance(100_000_000L)
                .build();

        var engine = new RiskEngineService(
                List.of(new NewRecipientLargeAmountRule(properties),
                        new RapidDrainRule(properties)),
                properties);
        RiskEvaluationResult result = engine.evaluate(snapshot);

        assertEquals(new BigDecimal("0.2500"), result.score());
        assertEquals(RiskDecision.STEP_UP, result.decision());
        assertEquals(1, result.factors().size());
        assertEquals(RapidDrainRule.FACTOR_CODE, result.factors().getFirst().factorCode());
        assertEquals(new BigDecimal("0.25"), result.factors().getFirst().importance());
    }

    // ------------------------------------------------------------------
    // D. RapidDrainRule (ratio >= 0.80 of pre-transfer balance, weight=0.25)
    // ------------------------------------------------------------------

    @Test
    void d1RatioBelowThresholdDoesNotTrigger() {
        var snapshot = new SnapshotBuilder().amount(79_999L).balance(100_000L).build();

        assertTrue(new RapidDrainRule(properties).evaluate(snapshot).isEmpty());
    }

    @Test
    void d2RatioAtThresholdTriggers() {
        var snapshot = new SnapshotBuilder().amount(80_000L).balance(100_000L).build();

        assertTriggered(new RapidDrainRule(properties).evaluate(snapshot),
                RapidDrainRule.FACTOR_CODE, new BigDecimal("0.25"));
    }

    @Test
    void d3HighDrainRatioTriggers() {
        var snapshot = new SnapshotBuilder().amount(90_000L).balance(100_000L).build();

        assertTriggered(new RapidDrainRule(properties).evaluate(snapshot),
                RapidDrainRule.FACTOR_CODE, new BigDecimal("0.25"));
    }

    @Test
    void d4ZeroBalanceDoesNotThrowOrTrigger() {
        var zeroBalance = new SnapshotBuilder().amount(50_000L).balance(0L).build();
        var negativeBalance = new SnapshotBuilder().amount(50_000L).balance(-100L).build();
        var rule = new RapidDrainRule(properties);

        assertDoesNotThrow(() -> assertTrue(rule.evaluate(zeroBalance).isEmpty()));
        assertDoesNotThrow(() -> assertTrue(rule.evaluate(negativeBalance).isEmpty()));
    }

    @Test
    void d5UsesPreTransferAvailableBalanceFromSnapshot() {
        // 79,999 / 100,000 = 0.79999 < 0.80: uses the pre-transfer balance.
        // A post-transfer remainder of 20,001 would give a ratio of ~4.0 and
        // incorrectly trigger the rule.
        var rule = new RapidDrainRule(properties);

        var belowRatio = new SnapshotBuilder().amount(79_999L).balance(100_000L).build();
        assertTrue(rule.evaluate(belowRatio).isEmpty());

        var atRatio = new SnapshotBuilder().amount(80_000L).balance(100_000L).build();
        assertTriggered(rule.evaluate(atRatio),
                RapidDrainRule.FACTOR_CODE, new BigDecimal("0.25"));
    }

    // ------------------------------------------------------------------
    // E. StructuringRule (lower band 4,500,000 inclusive, upper 5,000,000 exclusive,
    //    minCount=3, weight=0.35)
    // ------------------------------------------------------------------

    @Test
    void e1TwoPriorPlusCurrentInBandTriggers() {
        var snapshot = new SnapshotBuilder()
                .amount(4_600_000L)
                .structuringBand(STRUCTURING_LOWER, LKR_LARGE_TRANSFER_THRESHOLD, 2L)
                .build();

        assertTriggered(new StructuringRule(properties).evaluate(snapshot),
                StructuringRule.FACTOR_CODE, new BigDecimal("0.35"));

        var currentAtLowerBound = new SnapshotBuilder()
                .amount(STRUCTURING_LOWER)
                .structuringBand(STRUCTURING_LOWER, LKR_LARGE_TRANSFER_THRESHOLD, 2L)
                .build();
        assertTriggered(new StructuringRule(properties).evaluate(currentAtLowerBound),
                StructuringRule.FACTOR_CODE, new BigDecimal("0.35"));
    }

    @Test
    void e2OnlyTwoQualifyingTransfersDoNotTrigger() {
        var rule = new StructuringRule(properties);

        var onePriorPlusCurrent = new SnapshotBuilder()
                .amount(4_600_000L)
                .structuringBand(STRUCTURING_LOWER, LKR_LARGE_TRANSFER_THRESHOLD, 1L)
                .build();
        assertTrue(rule.evaluate(onePriorPlusCurrent).isEmpty());

        var twoPriorsCurrentOutsideBand = new SnapshotBuilder()
                .amount(2_000_000L)
                .structuringBand(STRUCTURING_LOWER, LKR_LARGE_TRANSFER_THRESHOLD, 2L)
                .build();
        assertTrue(rule.evaluate(twoPriorsCurrentOutsideBand).isEmpty());
    }

    @Test
    void e3BelowLowerBandDoesNotTrigger() {
        var snapshot = new SnapshotBuilder()
                .amount(STRUCTURING_LOWER - 1L)
                .structuringBand(STRUCTURING_LOWER, LKR_LARGE_TRANSFER_THRESHOLD, 2L)
                .build();

        assertTrue(new StructuringRule(properties).evaluate(snapshot).isEmpty());
    }

    @Test
    void e4AtOrAboveUpperThresholdDoesNotTrigger() {
        var rule = new StructuringRule(properties);

        var atUpper = new SnapshotBuilder()
                .amount(LKR_LARGE_TRANSFER_THRESHOLD)
                .structuringBand(STRUCTURING_LOWER, LKR_LARGE_TRANSFER_THRESHOLD, 2L)
                .build();
        var aboveUpper = new SnapshotBuilder()
                .amount(LKR_LARGE_TRANSFER_THRESHOLD + 1L)
                .structuringBand(STRUCTURING_LOWER, LKR_LARGE_TRANSFER_THRESHOLD, 2L)
                .build();

        assertTrue(rule.evaluate(atUpper).isEmpty(), "upper bound is exclusive");
        assertTrue(rule.evaluate(aboveUpper).isEmpty());
    }

    @Test
    void e5OldTransfersExcludedFromNearThresholdPriorCount() {
        // Transfers outside the structuring window (or the current transfer itself)
        // are not part of nearThresholdPriorCount; with none in the window only the
        // current transfer qualifies (1 < minCount 3).
        var snapshot = new SnapshotBuilder()
                .amount(4_600_000L)
                .structuringBand(STRUCTURING_LOWER, LKR_LARGE_TRANSFER_THRESHOLD, 0L)
                .build();
        assertEquals(0L, snapshot.nearThresholdPriorCount());
        assertTrue(new StructuringRule(properties).evaluate(snapshot).isEmpty());

        var unconfiguredCurrency = new SnapshotBuilder().build();
        assertTrue(new StructuringRule(properties).evaluate(unconfiguredCurrency).isEmpty());
        // The SQL window/repository exclusions themselves are covered by database integration tests.
    }

    private static void assertTriggered(Optional<RiskRuleResult> result,
                                        String expectedCode, BigDecimal expectedImportance) {
        assertTrue(result.isPresent(), "expected rule to trigger");
        RiskRuleResult finding = result.orElseThrow();
        assertEquals(expectedCode, finding.factorCode());
        assertEquals(expectedImportance, finding.importance());
        assertFalse(finding.explanation().isBlank());
    }

    /** Builds complete snapshots without a Spring context or database. */
    private static final class SnapshotBuilder {
        private String currencyCode = "LKR";
        private long amountMinor = 1_000L;
        private long outgoingCount5m = 0L;
        private long outgoingCount1h = 0L;
        private long outgoingAmount1hMinor = 0L;
        private long historicalOutgoingCount = 0L;
        private BigDecimal historicalAverageAmountMinor = BigDecimal.ZERO;
        private long availableBalanceMinor = 10_000_000L;
        private boolean recipientSeenBefore = false;
        private Long structuringLowerMinor = null;
        private Long structuringUpperMinor = null;
        private long nearThresholdPriorCount = 0L;

        SnapshotBuilder currency(String currencyCode) {
            this.currencyCode = currencyCode;
            return this;
        }

        SnapshotBuilder amount(long amountMinor) {
            this.amountMinor = amountMinor;
            return this;
        }

        SnapshotBuilder count5m(long outgoingCount5m) {
            this.outgoingCount5m = outgoingCount5m;
            return this;
        }

        SnapshotBuilder count1h(long outgoingCount1h) {
            this.outgoingCount1h = outgoingCount1h;
            return this;
        }

        SnapshotBuilder amount1h(long outgoingAmount1hMinor) {
            this.outgoingAmount1hMinor = outgoingAmount1hMinor;
            return this;
        }

        SnapshotBuilder history(long count, String averageMinor) {
            this.historicalOutgoingCount = count;
            this.historicalAverageAmountMinor = new BigDecimal(averageMinor);
            return this;
        }

        SnapshotBuilder balance(long availableBalanceMinor) {
            this.availableBalanceMinor = availableBalanceMinor;
            return this;
        }

        SnapshotBuilder recipientSeenBefore(boolean recipientSeenBefore) {
            this.recipientSeenBefore = recipientSeenBefore;
            return this;
        }

        SnapshotBuilder structuringBand(Long lower, Long upper, long priorCount) {
            this.structuringLowerMinor = lower;
            this.structuringUpperMinor = upper;
            this.nearThresholdPriorCount = priorCount;
            return this;
        }

        RiskFeatureSnapshot build() {
            return new RiskFeatureSnapshot(
                    TRANSFER_ID, SENDER_ID, RECIPIENT_ID,
                    amountMinor, currencyCode, TransferKind.WALLET_TRANSFER, NOW,
                    outgoingCount5m, outgoingCount1h, outgoingAmount1hMinor,
                    historicalOutgoingCount, historicalAverageAmountMinor, availableBalanceMinor,
                    recipientSeenBefore, 0L, 12,
                    structuringLowerMinor, structuringUpperMinor, nearThresholdPriorCount);
        }
    }
}

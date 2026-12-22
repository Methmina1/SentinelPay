package com.sentinelpay.backend.risk.config;

import jakarta.annotation.PostConstruct;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Externalised configuration for the Java rule engine. Every threshold, window
 * and weight lives here; rules never hard-code business limits.
 */
@Component
@Validated
@ConfigurationProperties(prefix = "sentinelpay.risk")
public class RiskProperties {

    @Valid
    @NotNull
    private Decision decision = new Decision();

    @Valid
    @NotNull
    private Weights weights = new Weights();

    @Valid
    @NotNull
    private History history = new History();

    @Valid
    @NotNull
    private Velocity velocity = new Velocity();

    @Valid
    @NotNull
    private NewRecipient newRecipient = new NewRecipient();

    @Valid
    @NotNull
    private RapidDrain rapidDrain = new RapidDrain();

    @Valid
    @NotNull
    private Structuring structuring = new Structuring();

    @PostConstruct
    void normaliseCurrencyCodes() {
        newRecipient.normalise();
    }

    public Decision getDecision() {
        return decision;
    }

    public void setDecision(Decision decision) {
        this.decision = decision;
    }

    public Weights getWeights() {
        return weights;
    }

    public void setWeights(Weights weights) {
        this.weights = weights;
    }

    public History getHistory() {
        return history;
    }

    public void setHistory(History history) {
        this.history = history;
    }

    public Velocity getVelocity() {
        return velocity;
    }

    public void setVelocity(Velocity velocity) {
        this.velocity = velocity;
    }

    public NewRecipient getNewRecipient() {
        return newRecipient;
    }

    public void setNewRecipient(NewRecipient newRecipient) {
        this.newRecipient = newRecipient;
    }

    public RapidDrain getRapidDrain() {
        return rapidDrain;
    }

    public void setRapidDrain(RapidDrain rapidDrain) {
        this.rapidDrain = rapidDrain;
    }

    public Structuring getStructuring() {
        return structuring;
    }

    public void setStructuring(Structuring structuring) {
        this.structuring = structuring;
    }

    public static class Decision {

        @NotNull
        @DecimalMin("0.0")
        @DecimalMax("1.0")
        private BigDecimal stepUp = new BigDecimal("0.25");

        @NotNull
        @DecimalMin("0.0")
        @DecimalMax("1.0")
        private BigDecimal hold = new BigDecimal("0.50");

        @NotNull
        @DecimalMin("0.0")
        @DecimalMax("1.0")
        private BigDecimal block = new BigDecimal("0.80");

        @AssertTrue(message = "decision thresholds must be ordered stepUp < hold < block")
        public boolean isOrdered() {
            return stepUp != null && hold != null && block != null
                    && stepUp.compareTo(hold) < 0
                    && hold.compareTo(block) < 0;
        }

        public BigDecimal getStepUp() {
            return stepUp;
        }

        public void setStepUp(BigDecimal stepUp) {
            this.stepUp = stepUp;
        }

        public BigDecimal getHold() {
            return hold;
        }

        public void setHold(BigDecimal hold) {
            this.hold = hold;
        }

        public BigDecimal getBlock() {
            return block;
        }

        public void setBlock(BigDecimal block) {
            this.block = block;
        }
    }

    public static class Weights {

        @NotNull
        @DecimalMin("0.0")
        @DecimalMax("1.0")
        private BigDecimal amountVsHistory = new BigDecimal("0.25");

        @NotNull
        @DecimalMin("0.0")
        @DecimalMax("1.0")
        private BigDecimal velocity = new BigDecimal("0.30");

        @NotNull
        @DecimalMin("0.0")
        @DecimalMax("1.0")
        private BigDecimal newRecipientLargeAmount = new BigDecimal("0.30");

        @NotNull
        @DecimalMin("0.0")
        @DecimalMax("1.0")
        private BigDecimal rapidDrain = new BigDecimal("0.25");

        @NotNull
        @DecimalMin("0.0")
        @DecimalMax("1.0")
        private BigDecimal structuring = new BigDecimal("0.35");

        public BigDecimal getAmountVsHistory() {
            return amountVsHistory;
        }

        public void setAmountVsHistory(BigDecimal amountVsHistory) {
            this.amountVsHistory = amountVsHistory;
        }

        public BigDecimal getVelocity() {
            return velocity;
        }

        public void setVelocity(BigDecimal velocity) {
            this.velocity = velocity;
        }

        public BigDecimal getNewRecipientLargeAmount() {
            return newRecipientLargeAmount;
        }

        public void setNewRecipientLargeAmount(BigDecimal newRecipientLargeAmount) {
            this.newRecipientLargeAmount = newRecipientLargeAmount;
        }

        public BigDecimal getRapidDrain() {
            return rapidDrain;
        }

        public void setRapidDrain(BigDecimal rapidDrain) {
            this.rapidDrain = rapidDrain;
        }

        public BigDecimal getStructuring() {
            return structuring;
        }

        public void setStructuring(BigDecimal structuring) {
            this.structuring = structuring;
        }
    }

    public static class History {

        @NotNull
        private Duration lookback = Duration.ofDays(30);

        @Min(0)
        private int minSamples = 5;

        @NotNull
        @DecimalMin("0.0")
        private BigDecimal amountMultiplier = new BigDecimal("3.0");

        public Duration getLookback() {
            return lookback;
        }

        public void setLookback(Duration lookback) {
            this.lookback = lookback;
        }

        public int getMinSamples() {
            return minSamples;
        }

        public void setMinSamples(int minSamples) {
            this.minSamples = minSamples;
        }

        public BigDecimal getAmountMultiplier() {
            return amountMultiplier;
        }

        public void setAmountMultiplier(BigDecimal amountMultiplier) {
            this.amountMultiplier = amountMultiplier;
        }
    }

    public static class Velocity {

        @NotNull
        private Duration window1 = Duration.ofMinutes(5);

        @Min(0)
        private int maxTransfersWindow1 = 3;

        @NotNull
        private Duration window2 = Duration.ofMinutes(60);

        @Min(0)
        private int maxTransfersWindow2 = 8;

        @Min(0)
        private long totalAmountWindow2Minor = 10_000_000L;

        public Duration getWindow1() {
            return window1;
        }

        public void setWindow1(Duration window1) {
            this.window1 = window1;
        }

        public int getMaxTransfersWindow1() {
            return maxTransfersWindow1;
        }

        public void setMaxTransfersWindow1(int maxTransfersWindow1) {
            this.maxTransfersWindow1 = maxTransfersWindow1;
        }

        public Duration getWindow2() {
            return window2;
        }

        public void setWindow2(Duration window2) {
            this.window2 = window2;
        }

        public int getMaxTransfersWindow2() {
            return maxTransfersWindow2;
        }

        public void setMaxTransfersWindow2(int maxTransfersWindow2) {
            this.maxTransfersWindow2 = maxTransfersWindow2;
        }

        public long getTotalAmountWindow2Minor() {
            return totalAmountWindow2Minor;
        }

        public void setTotalAmountWindow2Minor(long totalAmountWindow2Minor) {
            this.totalAmountWindow2Minor = totalAmountWindow2Minor;
        }
    }

    public static class NewRecipient {

        /** Currency code (upper case) -> large-transfer threshold in minor units. */
        @NotEmpty
        private Map<String, @Positive Long> largeTransferThresholdMinor = new HashMap<>(
                Map.of("LKR", 5_000_000L)
        );

        void normalise() {
            Map<String, Long> normalised = new HashMap<>();
            largeTransferThresholdMinor.forEach((code, threshold) -> {
                if (code == null || threshold == null) {
                    throw new IllegalStateException("Risk currency thresholds must be non-null");
                }
                normalised.put(code.trim().toUpperCase(Locale.ROOT), threshold);
            });
            largeTransferThresholdMinor = normalised;
        }

        public Long thresholdFor(String currencyCode) {
            if (currencyCode == null) {
                return null;
            }
            return largeTransferThresholdMinor.get(currencyCode.toUpperCase(Locale.ROOT));
        }

        public Map<String, Long> getLargeTransferThresholdMinor() {
            return largeTransferThresholdMinor;
        }

        public void setLargeTransferThresholdMinor(Map<String, Long> largeTransferThresholdMinor) {
            this.largeTransferThresholdMinor = largeTransferThresholdMinor == null
                    ? new HashMap<>()
                    : new HashMap<>(largeTransferThresholdMinor);
        }
    }

    public static class RapidDrain {

        @NotNull
        @DecimalMin("0.0")
        @DecimalMax("1.0")
        private BigDecimal ratio = new BigDecimal("0.80");

        public BigDecimal getRatio() {
            return ratio;
        }

        public void setRatio(BigDecimal ratio) {
            this.ratio = ratio;
        }
    }

    public static class Structuring {

        @NotNull
        private Duration window = Duration.ofMinutes(60);

        @NotNull
        @DecimalMin("0.0")
        @DecimalMax("1.0")
        private BigDecimal lowerRatio = new BigDecimal("0.90");

        @Min(1)
        private int minCount = 3;

        public Duration getWindow() {
            return window;
        }

        public void setWindow(Duration window) {
            this.window = window;
        }

        public BigDecimal getLowerRatio() {
            return lowerRatio;
        }

        public void setLowerRatio(BigDecimal lowerRatio) {
            this.lowerRatio = lowerRatio;
        }

        public int getMinCount() {
            return minCount;
        }

        public void setMinCount(int minCount) {
            this.minCount = minCount;
        }
    }
}

package com.sentinelpay.backend.risk.service;

import com.sentinelpay.backend.risk.config.RiskProperties;
import com.sentinelpay.backend.risk.model.RiskFeatureSnapshot;
import com.sentinelpay.backend.risk.repository.RiskFeatureRepository;
import com.sentinelpay.backend.transfer.entity.Transfer;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * Builds an immutable feature snapshot from actual PostgreSQL data. This class
 * collects facts only; it never evaluates risk or changes transfer/balance state.
 *
 * <p>The evaluation reference time is the current transfer's creation timestamp,
 * so future activity cannot leak into the baseline. The available balance is
 * passed in by TransferService, which reads it while holding the sender lock and
 * before any hold or ledger posting for this transfer.</p>
 */
@Service
public class RiskFeatureService {

    private final RiskFeatureRepository repository;
    private final RiskProperties properties;

    public RiskFeatureService(RiskFeatureRepository repository, RiskProperties properties) {
        this.repository = repository;
        this.properties = properties;
    }

    public RiskFeatureSnapshot buildSnapshot(
            Transfer transfer,
            String currencyCode,
            long availableBalanceMinor
    ) {
        if (transfer == null || transfer.getId() == null || transfer.getCreatedAt() == null) {
            throw new IllegalArgumentException("A persisted transfer with a creation time is required");
        }
        if (currencyCode == null || currencyCode.isBlank()) {
            throw new IllegalArgumentException("Currency code is required for risk feature collection");
        }

        UUID currentId = transfer.getId();
        UUID sender = transfer.getSenderAccountId();
        UUID recipient = transfer.getRecipientAccountId();
        var reference = transfer.getCreatedAt();

        RiskFeatureRepository.WindowStats fiveMinutes = repository.outgoingInWindow(
                sender,
                reference.minus(properties.getVelocity().getWindow1()),
                reference,
                currentId
        );
        RiskFeatureRepository.WindowStats oneHour = repository.outgoingInWindow(
                sender,
                reference.minus(properties.getVelocity().getWindow2()),
                reference,
                currentId
        );
        RiskFeatureRepository.HistoryStats history = repository.historicalOutgoing(
                sender,
                reference,
                properties.getHistory().getLookback(),
                currentId
        );
        boolean recipientSeenBefore = repository.previousTransferToRecipient(
                sender, recipient, reference, currentId
        );
        long recipientInbound1h = repository.recipientInboundInWindow(
                recipient,
                reference.minus(properties.getVelocity().getWindow2()),
                reference,
                currentId
        );

        Long threshold = properties.getNewRecipient().thresholdFor(currencyCode);
        Long lower = null;
        Long upper = null;
        long nearThresholdPrior = 0;
        if (threshold != null) {
            BigDecimal lowerExact = BigDecimal.valueOf(threshold)
                    .multiply(properties.getStructuring().getLowerRatio())
                    .setScale(0, RoundingMode.CEILING);
            lower = lowerExact.longValueExact();
            upper = threshold;
            nearThresholdPrior = repository.nearThresholdOutgoingCount(
                    sender,
                    reference.minus(properties.getStructuring().getWindow()),
                    reference,
                    lower,
                    upper,
                    currentId
            );
        }

        return new RiskFeatureSnapshot(
                currentId,
                sender,
                recipient,
                transfer.getAmountMinor(),
                currencyCode,
                transfer.getTransferKind(),
                reference,
                fiveMinutes.count(),
                oneHour.count(),
                oneHour.totalAmountMinor(),
                history.count(),
                history.averageAmountMinor(),
                availableBalanceMinor,
                recipientSeenBefore,
                recipientInbound1h,
                reference.atZone(ZoneOffset.UTC).getHour(),
                lower,
                upper,
                nearThresholdPrior
        );
    }
}

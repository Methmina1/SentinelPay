package com.sentinelpay.backend.risk.service;

import com.sentinelpay.backend.audit.AuditEventService;
import com.sentinelpay.backend.risk.entity.RiskAssessment;
import com.sentinelpay.backend.risk.entity.RiskFactor;
import com.sentinelpay.backend.risk.enums.RiskFactorType;
import com.sentinelpay.backend.risk.enums.RiskScoringSource;
import com.sentinelpay.backend.risk.model.RiskEvaluationResult;
import com.sentinelpay.backend.risk.repository.RiskAssessmentRepository;
import com.sentinelpay.backend.risk.repository.RiskFactorRepository;
import com.sentinelpay.backend.transfer.entity.Transfer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Coordinates feature collection, rule evaluation and append-only persistence.
 * Every operation is mandatory-transactional: an assessment can never commit
 * independently of the transfer it evaluates.
 */
@Service
public class RiskAssessmentService {

    private final RiskFeatureService featureService;
    private final RiskEngineService engineService;
    private final RiskAssessmentRepository assessmentRepository;
    private final RiskFactorRepository factorRepository;
    private final AuditEventService auditEventService;

    public RiskAssessmentService(
            RiskFeatureService featureService,
            RiskEngineService engineService,
            RiskAssessmentRepository assessmentRepository,
            RiskFactorRepository factorRepository,
            AuditEventService auditEventService
    ) {
        this.featureService = featureService;
        this.engineService = engineService;
        this.assessmentRepository = assessmentRepository;
        this.factorRepository = factorRepository;
        this.auditEventService = auditEventService;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public RiskEvaluationResult assess(
            Transfer transfer,
            String currencyCode,
            long availableBalanceMinor,
            UUID actorUserId,
            UUID correlationId
    ) {
        var snapshot = featureService.buildSnapshot(transfer, currencyCode, availableBalanceMinor);
        RiskEvaluationResult result = engineService.evaluate(snapshot);

        RiskAssessment assessment = assessmentRepository.save(new RiskAssessment(
                transfer.getId(),
                result.score(),
                RiskScoringSource.RULES_ONLY,
                null,
                result.decision(),
                Instant.now()
        ));

        List<RiskFactor> factors = result.factors().stream()
                .map(factor -> new RiskFactor(
                        assessment.getId(),
                        factor.rank(),
                        RiskFactorType.RULE,
                        factor.factorCode(),
                        factor.explanation(),
                        factor.importance()
                ))
                .toList();
        factorRepository.saveAll(factors);

        auditEventService.recordTransferEvent(
                actorUserId,
                transfer.getId(),
                "RISK_DECISION",
                correlationId,
                auditDetails(result)
        );

        return result;
    }

    private String auditDetails(RiskEvaluationResult result) {
        String factorCodes = result.factors().stream()
                .map(RiskEvaluationResult.RankedFactor::factorCode)
                .collect(Collectors.joining(","));
        return "decision=" + result.decision().name()
                + ";score=" + result.score().toPlainString()
                + ";scoringSource=" + RiskScoringSource.RULES_ONLY.name()
                + ";factors=" + (factorCodes.isEmpty() ? "none" : factorCodes);
    }
}

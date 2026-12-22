package com.sentinelpay.backend.risk.entity;

import com.sentinelpay.backend.risk.enums.RiskFactorType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/** Explainable, append-only factor belonging to one risk assessment. */
@Entity
@Table(name = "risk_factors")
public class RiskFactor {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "risk_assessment_id", nullable = false, updatable = false)
    private UUID riskAssessmentId;

    @Column(name = "factor_rank", nullable = false, updatable = false, columnDefinition = "smallint")
    private short factorRank;

    @Enumerated(EnumType.STRING)
    @Column(name = "factor_type", nullable = false, length = 8, updatable = false)
    private RiskFactorType factorType;

    @Column(name = "factor_code", nullable = false, length = 100, updatable = false)
    private String factorCode;

    @Column(name = "explanation", nullable = false, length = 500, updatable = false)
    private String explanation;

    @Column(name = "importance", precision = 12, scale = 6)
    private BigDecimal importance;

    protected RiskFactor() {
        // Required by JPA
    }

    public RiskFactor(
            UUID riskAssessmentId,
            int factorRank,
            RiskFactorType factorType,
            String factorCode,
            String explanation,
            BigDecimal importance
    ) {
        if (factorRank < 1 || factorRank > Short.MAX_VALUE) {
            throw new IllegalArgumentException("Factor rank must be a positive smallint");
        }
        this.riskAssessmentId = Objects.requireNonNull(riskAssessmentId, "Assessment ID is required");
        this.factorRank = (short) factorRank;
        this.factorType = Objects.requireNonNull(factorType, "Factor type is required");
        this.factorCode = Objects.requireNonNull(factorCode, "Factor code is required");
        this.explanation = Objects.requireNonNull(explanation, "Explanation is required");
        this.importance = importance;
    }

    public UUID getId() {
        return id;
    }

    public UUID getRiskAssessmentId() {
        return riskAssessmentId;
    }

    public int getFactorRank() {
        return factorRank;
    }

    public RiskFactorType getFactorType() {
        return factorType;
    }

    public String getFactorCode() {
        return factorCode;
    }

    public String getExplanation() {
        return explanation;
    }

    public BigDecimal getImportance() {
        return importance;
    }
}

package com.sentinelpay.backend.risk.entity;

import com.sentinelpay.backend.risk.enums.RiskDecision;
import com.sentinelpay.backend.risk.enums.RiskScoringSource;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Append-only historical record of one transfer's risk decision. */
@Entity
@Table(name = "risk_assessments")
public class RiskAssessment {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "transfer_id", nullable = false, updatable = false)
    private UUID transferId;

    @Column(name = "score", nullable = false, precision = 5, scale = 4)
    private BigDecimal score;

    @Enumerated(EnumType.STRING)
    @Column(name = "scoring_source", nullable = false, length = 20, updatable = false)
    private RiskScoringSource scoringSource;

    @Column(name = "model_version", length = 100, updatable = false)
    private String modelVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "decision", nullable = false, length = 10, updatable = false)
    private RiskDecision decision;

    @Column(name = "assessed_at", nullable = false, updatable = false)
    private Instant assessedAt;

    protected RiskAssessment() {
        // Required by JPA
    }

    public RiskAssessment(
            UUID transferId,
            BigDecimal score,
            RiskScoringSource scoringSource,
            String modelVersion,
            RiskDecision decision,
            Instant assessedAt
    ) {
        this.transferId = Objects.requireNonNull(transferId, "Transfer ID is required");
        this.score = Objects.requireNonNull(score, "Score is required");
        this.scoringSource = Objects.requireNonNull(scoringSource, "Scoring source is required");
        this.modelVersion = modelVersion;
        this.decision = Objects.requireNonNull(decision, "Decision is required");
        this.assessedAt = Objects.requireNonNull(assessedAt, "Assessment time is required");
    }

    public UUID getId() {
        return id;
    }

    public UUID getTransferId() {
        return transferId;
    }

    public BigDecimal getScore() {
        return score;
    }

    public RiskScoringSource getScoringSource() {
        return scoringSource;
    }

    public String getModelVersion() {
        return modelVersion;
    }

    public RiskDecision getDecision() {
        return decision;
    }

    public Instant getAssessedAt() {
        return assessedAt;
    }
}

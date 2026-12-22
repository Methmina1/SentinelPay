package com.sentinelpay.backend.risk.repository;

import com.sentinelpay.backend.risk.entity.RiskFactor;
import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.UUID;

/** Append-only persistence for explainable risk factors. */
public interface RiskFactorRepository extends Repository<RiskFactor, UUID> {

    <S extends RiskFactor> List<S> saveAll(Iterable<S> entities);

    List<RiskFactor> findByRiskAssessmentIdOrderByFactorRankAsc(UUID riskAssessmentId);
}

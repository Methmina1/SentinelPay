package com.sentinelpay.backend.risk.repository;

import com.sentinelpay.backend.risk.entity.RiskAssessment;
import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.UUID;

/**
 * Append-only persistence for historical risk decisions. No update or delete
 * operation is exposed by design.
 */
public interface RiskAssessmentRepository extends Repository<RiskAssessment, UUID> {

    <S extends RiskAssessment> S save(S entity);

    List<RiskAssessment> findByTransferIdOrderByAssessedAtDesc(UUID transferId);
}

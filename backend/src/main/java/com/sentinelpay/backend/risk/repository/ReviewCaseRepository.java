package com.sentinelpay.backend.risk.repository;

import com.sentinelpay.backend.risk.entity.ReviewCase;
import com.sentinelpay.backend.risk.enums.ReviewCaseStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

/** Persistence operations for review cases, including the analyst queue and locking. */
public interface ReviewCaseRepository extends Repository<ReviewCase, UUID> {

    <S extends ReviewCase> S save(S entity);

    <S extends ReviewCase> S saveAndFlush(S entity);

    Optional<ReviewCase> findById(UUID id);

    Optional<ReviewCase> findByTransferId(UUID transferId);

    Page<ReviewCase> findByStatus(ReviewCaseStatus status, Pageable pageable);

    /** Must be acquired first in every locking workflow (cases -> transfers -> holds). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM ReviewCase c WHERE c.id = :caseId")
    Optional<ReviewCase> findByIdForUpdate(@Param("caseId") UUID caseId);
}

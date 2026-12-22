package com.sentinelpay.backend.risk.repository;

import com.sentinelpay.backend.risk.entity.ReviewCase;
import org.springframework.data.repository.Repository;

import java.util.Optional;
import java.util.UUID;

/** Minimal operations needed to create and read review cases. */
public interface ReviewCaseRepository extends Repository<ReviewCase, UUID> {

    <S extends ReviewCase> S save(S entity);

    Optional<ReviewCase> findByTransferId(UUID transferId);
}

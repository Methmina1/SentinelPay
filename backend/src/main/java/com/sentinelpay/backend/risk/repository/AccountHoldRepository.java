package com.sentinelpay.backend.risk.repository;

import com.sentinelpay.backend.risk.entity.AccountHold;
import org.springframework.data.repository.Repository;

import java.util.Optional;
import java.util.UUID;

/** Minimal operations needed to create and read account holds. */
public interface AccountHoldRepository extends Repository<AccountHold, UUID> {

    <S extends AccountHold> S save(S entity);

    Optional<AccountHold> findByTransferId(UUID transferId);
}

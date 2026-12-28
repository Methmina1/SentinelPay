package com.sentinelpay.backend.risk.repository;

import com.sentinelpay.backend.risk.entity.AccountHold;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence operations for account holds. */
public interface AccountHoldRepository extends Repository<AccountHold, UUID> {

    <S extends AccountHold> S save(S entity);

    <S extends AccountHold> S saveAndFlush(S entity);

    Optional<AccountHold> findByTransferId(UUID transferId);

    List<AccountHold> findAllByTransferIdIn(Collection<UUID> transferIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT h FROM AccountHold h WHERE h.transferId = :transferId")
    Optional<AccountHold> findByTransferIdForUpdate(@Param("transferId") UUID transferId);
}

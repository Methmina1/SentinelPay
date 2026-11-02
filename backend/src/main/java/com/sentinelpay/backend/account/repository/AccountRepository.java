package com.sentinelpay.backend.account.repository;

import com.sentinelpay.backend.account.entity.Account;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AccountRepository
        extends JpaRepository<Account, UUID> {

    List<Account> findByOwnerUserIdOrderByCreatedAtDesc(
            UUID ownerUserId
    );

    Optional<Account> findByIdAndOwnerUserId(
            UUID id,
            UUID ownerUserId
    );

    boolean existsByOwnerUserIdAndCurrencyCode(
            UUID ownerUserId,
            String currencyCode
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Account a WHERE a.id = :id")
    Optional<Account> lockById(@Param("id") UUID id);
}
package com.sentinelpay.backend.transfer.repository;

import com.sentinelpay.backend.transfer.entity.Transfer;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface TransferRepository extends JpaRepository<Transfer, UUID> {

    @Query("""
            SELECT t FROM Transfer t
            WHERE t.id = :transferId
              AND (
                EXISTS (
                    SELECT 1 FROM Account a
                    WHERE a.id = t.senderAccountId AND a.ownerUserId = :userId
                )
                OR EXISTS (
                    SELECT 1 FROM Account a
                    WHERE a.id = t.recipientAccountId AND a.ownerUserId = :userId
                )
              )
            """)
    Optional<Transfer> findVisibleForUserById(
            @Param("userId") UUID userId,
            @Param("transferId") UUID transferId
    );

    @Query("""
            SELECT t FROM Transfer t
            WHERE EXISTS (
                    SELECT 1 FROM Account a
                    WHERE a.id = t.senderAccountId AND a.ownerUserId = :userId
                  )
               OR EXISTS (
                    SELECT 1 FROM Account a
                    WHERE a.id = t.recipientAccountId AND a.ownerUserId = :userId
                  )
            """)
    Page<Transfer> findVisibleForUser(
            @Param("userId") UUID userId,
            Pageable pageable
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM Transfer t WHERE t.id = :transferId")
    Optional<Transfer> findByIdForUpdate(@Param("transferId") UUID transferId);
}

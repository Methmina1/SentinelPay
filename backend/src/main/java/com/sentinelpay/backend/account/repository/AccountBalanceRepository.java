package com.sentinelpay.backend.account.repository;

import com.sentinelpay.backend.account.entity.Account;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface AccountBalanceRepository
        extends Repository<Account, UUID> {

    interface BalanceRow {

        UUID getAccountId();

        String getCurrencyCode();

        Long getPostedBalanceMinor();

        Long getReservedMinor();

        Long getAvailableMinor();
    }

    @Query(value = """
        SELECT
            account_id AS "accountId",
            currency_code AS "currencyCode",
            posted_balance_minor AS "postedBalanceMinor",
            reserved_minor AS "reservedMinor",
            available_minor AS "availableMinor"
        FROM account_balances
        WHERE account_id = :accountId
        """, nativeQuery = true)
    Optional<BalanceRow> findBalanceByAccountId(
            @Param("accountId") UUID accountId
    );
}
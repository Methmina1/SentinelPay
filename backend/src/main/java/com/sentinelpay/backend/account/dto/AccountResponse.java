package com.sentinelpay.backend.account.dto;

import com.sentinelpay.backend.account.entity.Account;

import java.time.Instant;
import java.util.UUID;

public record AccountResponse(
        UUID id,
        String currencyCode,
        Account.AccountType accountType,
        Instant createdAt
) {

    public static AccountResponse from(Account account) {
        return new AccountResponse(
                account.getId(),
                account.getCurrencyCode(),
                account.getAccountType(),
                account.getCreatedAt()
        );
    }
}
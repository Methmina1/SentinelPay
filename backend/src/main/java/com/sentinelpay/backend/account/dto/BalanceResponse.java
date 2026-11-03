package com.sentinelpay.backend.account.dto;

import com.sentinelpay.backend.account.repository
        .AccountBalanceRepository.BalanceRow;

import java.util.UUID;

public record BalanceResponse(
        UUID accountId,
        String currencyCode,
        long postedBalanceMinor,
        long reservedMinor,
        long availableMinor
) {

    public static BalanceResponse from(BalanceRow row) {
        return new BalanceResponse(
                row.getAccountId(),
                row.getCurrencyCode(),
                row.getPostedBalanceMinor(),
                row.getReservedMinor(),
                row.getAvailableMinor()
        );
    }
}
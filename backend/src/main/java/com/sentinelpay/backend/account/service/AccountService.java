package com.sentinelpay.backend.account.service;

import com.sentinelpay.backend.account.entity.Account;
import com.sentinelpay.backend.account.repository.AccountRepository;
import com.sentinelpay.backend.account.repository.AccountBalanceRepository;
import com.sentinelpay.backend.account.dto.BalanceResponse;
import com.sentinelpay.backend.account.dto.AccountResponse;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class AccountService {

    private final AccountRepository accountRepository;
    private final AccountBalanceRepository accountBalanceRepository;

    public AccountService(
            AccountRepository accountRepository,
            AccountBalanceRepository accountBalanceRepository) {
        this.accountRepository = accountRepository;
        this.accountBalanceRepository = accountBalanceRepository;
    }

    // NEW ACCOUNT CREATION
    @Transactional
    public AccountResponse createAccount(UUID id, String currencyCode) {
        if (id == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "User ID is Required");
        }
        String normalizedCurrencyCode = normalizeCurrencyCode(currencyCode);
        if (accountRepository.existsByOwnerUserIdAndCurrencyCode(id, normalizedCurrencyCode)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "An account is already registered to this ID with the Currency: " + normalizedCurrencyCode);
        }
        try {
            Account save = accountRepository.saveAndFlush(Account.customer(id, normalizedCurrencyCode));
            return AccountResponse.from(save);
        } catch (DataIntegrityViolationException ex) {
            // Handles concurrent create requests that pass the existence check.
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "An account is already registered to this ID with the Currency: " + normalizedCurrencyCode, ex);
        }
    }

    // SEARCHING ACCOUNTS BELONGS TO A SPECIFIC USER ID
    @Transactional(readOnly = true)
    public List<AccountResponse> getAccount(UUID id) {
        if (id == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "User ID is Required");
        }
        return accountRepository.findByOwnerUserIdOrderByCreatedAtDesc(id)
                .stream()
                .map(AccountResponse::from)
                .toList();
    }

    // GET SPECIFIC USER ACCOUNTS
    @Transactional(readOnly = true)
    public AccountResponse getAccountForUser(UUID id, UUID accountId) {
        if (id == null || accountId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "User ID and Account ID are Required");
        }
        return AccountResponse.from(assertOwnership(id, accountId));
    }

    // GET THE BALANCE FOR USERS
    @Transactional(readOnly = true)
    public BalanceResponse getBalanceForUser(
            UUID userId,
            UUID accountId
    ) {
        assertOwnership(userId, accountId);

        return accountBalanceRepository
                .findBalanceByAccountId(accountId)
                .map(BalanceResponse::from)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Balance not found"
                ));
    }

    //HELPER FUNCTION
    public String normalizeCurrencyCode(String currencyCode) {
        if (currencyCode == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "currencyCode is required");
        }
        String currency = currencyCode.trim().toUpperCase(Locale.ROOT);

        if (!currency.matches("[A-Z]{3}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid currency code");
        }
        return currency;
    }

    @Transactional(readOnly = true)
    public Account assertOwnership(UUID id, UUID accountId) {
        if (id == null || accountId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "User ID and Account ID are Required");
        }
        return accountRepository.findByIdAndOwnerUserId(accountId, id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found"));
    }

}

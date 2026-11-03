package com.sentinelpay.backend.account.service;

import com.sentinelpay.backend.account.entity.Account;
import com.sentinelpay.backend.account.repository.AccountRepository;
import com.sentinelpay.backend.account.repository.AccountBalanceRepository;
import com.sentinelpay.backend.account.dto.BalanceResponse;
import com.sentinelpay.backend.account.dto.AccountResponse;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class AccountService {

    private AccountRepository accountRepository;
    private AccountBalanceRepository accountBalanceRepository;

    public AccountService(
            AccountRepository accountRepository,
            AccountBalanceRepository accountBalanceRepository) {
        this.accountRepository = accountRepository;
        this.accountBalanceRepository = accountBalanceRepository;
    }

    // NEW ACCOUNT CREATION
    public AccountResponse createAccount(UUID Id, String currencyCode) {
        if(Id == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "User ID is Required");
        }
        String normalizedCurrencyCode = normalizeCurrencyCode(currencyCode);
        if(accountRepository.existsByOwnerUserIdAndCurrencyCode(Id, normalizedCurrencyCode)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "An account is already registered to this ID with the Currency: " + normalizedCurrencyCode);
        }
        Account save = accountRepository.saveAndFlush(Account.customer(Id, normalizedCurrencyCode));
        return AccountResponse.from(save);
    }

    // SEARCHING ACCOUNTS BELONGS TO A SPECIFIC USER ID
    @Transactional(readOnly = true)
    public List<AccountResponse> getAccount(UUID Id) {
        if(Id == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "User ID is Required");
        }
        return accountRepository.findByOwnerUserIdOrderByCreatedAtDesc(Id)
                .stream()
                .map(AccountResponse::from)
                .toList();
    }

    // GET SPECIFIC USER ACCOUNTS
    @Transactional(readOnly = true)
    public AccountResponse getAccountForUser(UUID Id, UUID accountID) {
        if(Id == null || accountID == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "User ID is Required");
        }
        return AccountResponse.from(assertOwnership(Id, accountID));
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
        if(currencyCode == null){
            throw new  ResponseStatusException(HttpStatus.BAD_REQUEST, "currencyCode is null");
        }
        String currency = currencyCode.trim().toUpperCase(Locale.ROOT);

        if(!currencyCode.matches("[A-Z]{3}")){
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid currency code");
        }
        return currency;
    }

    @Transactional(readOnly = true)
    public Account assertOwnership(UUID Id, UUID accountId) {
        if(Id == null || accountId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "User ID and Account ID are Required");
        }
        return accountRepository.findByIdAndOwnerUserId(accountId, Id)
                .orElseThrow(() -> new  ResponseStatusException(HttpStatus.BAD_REQUEST, "Account not found"));
    }

}
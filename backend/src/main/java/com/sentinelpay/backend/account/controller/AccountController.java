package com.sentinelpay.backend.account.controller;

import com.sentinelpay.backend.account.dto.AccountResponse;
import com.sentinelpay.backend.account.dto.BalanceResponse;
import com.sentinelpay.backend.account.service.AccountService;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import jakarta.validation.constraints.Pattern;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

@Validated
@RestController
@RequestMapping("api/v1/accounts")
public class AccountController {

    private final AccountService accountService;

    public AccountController(AccountService accountService){
        this.accountService = accountService;
    }

    //ACCOUNT CREATION
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AccountResponse createAccount(
            Principal principal,
            @RequestParam(defaultValue = "LKR")
            @Pattern(regexp = "^[A-Za-z]{3}$", message = "currency must be a 3-letter ISO code")
            String currency) {
        return accountService.createAccount(
                currentUserId(principal),
                currency
        );
    }

    //GETTING A LIST OF ACCOUNTS BELONGS TO A SPECIFIC USER
    @GetMapping("/me")
    public List<AccountResponse> getMyAccounts(Principal principal) {
        return accountService.getAccount(currentUserId(principal));
    }

    //GETTING THE ACCOUNT BELONGS TO A SPECIFIC ACCOUNT ID
    @GetMapping("/{accountId}")
    public AccountResponse getAccount(Principal principal, @PathVariable UUID accountId) {
        return accountService.getAccountForUser(currentUserId(principal), accountId);
    }

    //GETTING THE BALANCE FOR EACH ACCOUNT
    @GetMapping("/{accountId}/balance")
    public BalanceResponse getBalance(Principal principal, @PathVariable UUID accountId) {
        return accountService.getBalanceForUser(currentUserId(principal), accountId);
    }

    // HELPER FUNCTIONS
    private UUID currentUserId(Principal principal){
        if (principal == null || principal.getName() == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Login required"
            );
        }
        try {
            return UUID.fromString(principal.getName());
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication principal must contain the user UUID",
                    ex
            );
        }
    }
}

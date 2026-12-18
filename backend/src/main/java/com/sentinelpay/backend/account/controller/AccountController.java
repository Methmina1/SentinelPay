package com.sentinelpay.backend.account.controller;

import com.sentinelpay.backend.account.dto.AccountResponse;
import com.sentinelpay.backend.account.dto.BalanceResponse;
import com.sentinelpay.backend.account.service.AccountService;
import com.sentinelpay.backend.security.AuthenticatedUserPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import jakarta.validation.constraints.Pattern;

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
            Authentication authentication,
            @RequestParam(defaultValue = "LKR")
            @Pattern(regexp = "^[A-Za-z]{3}$", message = "currency must be a 3-letter ISO code")
            String currency) {
        return accountService.createAccount(
                currentUserId(authentication),
                currency
        );
    }

    //GETTING A LIST OF ACCOUNTS BELONGS TO A SPECIFIC USER
    @GetMapping("/me")
    public List<AccountResponse> getMyAccounts(Authentication authentication) {
        return accountService.getAccount(currentUserId(authentication));
    }

    //GETTING THE ACCOUNT BELONGS TO A SPECIFIC ACCOUNT ID
    @GetMapping("/{accountId}")
    public AccountResponse getAccount(Authentication authentication, @PathVariable UUID accountId) {
        return accountService.getAccountForUser(currentUserId(authentication), accountId);
    }

    //GETTING THE BALANCE FOR EACH ACCOUNT
    @GetMapping("/{accountId}/balance")
    public BalanceResponse getBalance(Authentication authentication, @PathVariable UUID accountId) {
        return accountService.getBalanceForUser(currentUserId(authentication), accountId);
    }

    // HELPER FUNCTIONS
    private UUID currentUserId(Authentication authentication){
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUserPrincipal principal)) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required"
            );
        }
        return principal.getUserId();
    }
}

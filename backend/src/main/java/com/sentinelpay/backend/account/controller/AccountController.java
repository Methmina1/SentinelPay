package com.sentinelpay.backend.account.controller;

import com.sentinelpay.backend.account.dto.AccountResponse;
import com.sentinelpay.backend.account.dto.BalanceResponse;
import com.sentinelpay.backend.account.service.AccountService;

import com.sentinelpay.backend.account.service.AccountService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("api/v1/accounts")
public class AccountController {

    private final AccountService accountService;

    public AccountController(AccountService accountService){
        this.accountService = accountService;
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
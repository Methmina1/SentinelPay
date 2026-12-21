package com.sentinelpay.backend.account.controller;

import com.sentinelpay.backend.account.dto.AccountResponse;
import com.sentinelpay.backend.account.dto.BalanceResponse;
import com.sentinelpay.backend.account.entity.Account;
import com.sentinelpay.backend.account.service.AccountService;
import com.sentinelpay.backend.security.AuthenticatedUserPrincipal;
import com.sentinelpay.backend.user.enums.UserRole;
import com.sentinelpay.backend.user.enums.UserStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AccountControllerTests {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID ACCOUNT_ID = UUID.randomUUID();
    private static final String BASE = "/api/v1/accounts";
    private static final UsernamePasswordAuthenticationToken AUTH = auth(USER_ID);

    private AccountService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(AccountService.class);
        mvc = MockMvcBuilders.standaloneSetup(new AccountController(service)).build();
        SecurityContextHolder.getContext().setAuthentication(AUTH);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void createAccountUsesDefaultCurrencyAndReturnsCreated() throws Exception {
        when(service.createAccount(USER_ID, "LKR")).thenReturn(account("LKR"));

        mvc.perform(post(BASE).principal(AUTH).param("currency", "LKR"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(ACCOUNT_ID.toString()))
                .andExpect(jsonPath("$.currencyCode").value("LKR"));

        verify(service).createAccount(USER_ID, "LKR");
    }

    @Test
    void createAccountPassesRequestedCurrency() throws Exception {
        when(service.createAccount(USER_ID, "EUR")).thenReturn(account());

        mvc.perform(post(BASE).principal(AUTH).param("currency", "EUR"))
                .andExpect(status().isCreated());

        verify(service).createAccount(USER_ID, "EUR");
    }

    @Test
    void getMyAccountsReturnsCurrentUsersAccounts() throws Exception {
        when(service.getAccount(USER_ID)).thenReturn(List.of(account()));

        mvc.perform(get(BASE + "/me").principal(AUTH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(ACCOUNT_ID.toString()));

        verify(service).getAccount(USER_ID);
    }

    @Test
    void getAccountUsesCurrentUserAndPathId() throws Exception {
        when(service.getAccountForUser(USER_ID, ACCOUNT_ID)).thenReturn(account());

        mvc.perform(get(BASE + "/" + ACCOUNT_ID).principal(AUTH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ACCOUNT_ID.toString()));

        verify(service).getAccountForUser(USER_ID, ACCOUNT_ID);
    }

    @Test
    void getBalanceUsesCurrentUserAndPathId() throws Exception {
        when(service.getBalanceForUser(USER_ID, ACCOUNT_ID))
                .thenReturn(new BalanceResponse(ACCOUNT_ID, "USD", 1000, 250, 750));

        mvc.perform(get(BASE + "/" + ACCOUNT_ID + "/balance").principal(AUTH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(ACCOUNT_ID.toString()))
                .andExpect(jsonPath("$.availableMinor").value(750));

        verify(service).getBalanceForUser(USER_ID, ACCOUNT_ID);
    }

    @Test
    void missingPrincipalReturnsUnauthorizedWithoutCallingService() throws Exception {
        SecurityContextHolder.clearContext();
        mvc.perform(get(BASE + "/me"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(service);
    }

    @Test
    void invalidPrincipalReturnsUnauthorizedWithoutCallingService() throws Exception {
        SecurityContextHolder.clearContext();
        mvc.perform(post(BASE).principal(new UsernamePasswordAuthenticationToken("not-a-uuid", null)))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(service);
    }

    @Test
    void serviceErrorsKeepTheirHttpStatus() throws Exception {
        when(service.getAccountForUser(USER_ID, ACCOUNT_ID))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Account not found"));

        mvc.perform(get(BASE + "/" + ACCOUNT_ID).principal(AUTH))
                .andExpect(status().isBadRequest());
    }

    private static UsernamePasswordAuthenticationToken auth(UUID userId) {
        AuthenticatedUserPrincipal principal = new AuthenticatedUserPrincipal(userId, "user@example.com", UserRole.CUSTOMER, UserStatus.ACTIVE);
        return new UsernamePasswordAuthenticationToken(principal, null, List.of());
    }

    private static AccountResponse account() {
        return account("USD");
    }

    private static AccountResponse account(String currencyCode) {
        return new AccountResponse(ACCOUNT_ID, currencyCode, Account.AccountType.CUSTOMER,
                Instant.parse("2026-01-01T00:00:00Z"));
    }
}


package com.sentinelpay.backend.account.service;

import com.sentinelpay.backend.account.dto.AccountResponse;
import com.sentinelpay.backend.account.dto.BalanceResponse;
import com.sentinelpay.backend.account.entity.Account;
import com.sentinelpay.backend.account.repository.AccountBalanceRepository;
import com.sentinelpay.backend.account.repository.AccountRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccountServiceTests {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID ACCOUNT_ID = UUID.randomUUID();
    private static final Instant CREATED_AT = Instant.parse("2026-01-01T00:00:00Z");

    @Mock private AccountRepository accountRepository;
    @Mock private AccountBalanceRepository balanceRepository;
    @Mock private AccountBalanceRepository.BalanceRow balanceRow;

    private AccountService service;

    @BeforeEach
    void setUp() {
        service = new AccountService(accountRepository, balanceRepository);
    }

    @Test
    void createAccountNormalizesCurrencyAndReturnsSavedAccount() {
        Account saved = account(ACCOUNT_ID, "USD");
        when(accountRepository.saveAndFlush(any(Account.class))).thenReturn(saved);

        AccountResponse response = service.createAccount(USER_ID, " usd ");

        ArgumentCaptor<Account> captor = ArgumentCaptor.forClass(Account.class);
        verify(accountRepository).existsByOwnerUserIdAndCurrencyCode(USER_ID, "USD");
        verify(accountRepository).saveAndFlush(captor.capture());
        assertEquals(USER_ID, captor.getValue().getOwnerUserId());
        assertEquals("USD", captor.getValue().getCurrencyCode());
        assertEquals(Account.AccountType.CUSTOMER, captor.getValue().getAccountType());
        assertEquals(ACCOUNT_ID, response.id());
        assertEquals("USD", response.currencyCode());
        assertEquals(CREATED_AT, response.createdAt());
    }

    @Test
    void createAccountRejectsMissingUserAndInvalidCurrencyBeforeRepositoryAccess() {
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.createAccount(null, "USD"));
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.createAccount(USER_ID, null));
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.createAccount(USER_ID, "US"));
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.createAccount(USER_ID, "U1D"));
        verifyNoInteractions(accountRepository, balanceRepository);
    }

    @Test
        void createAccountRejectsDuplicateCurrencyWithoutSaving() {
        when(accountRepository.existsByOwnerUserIdAndCurrencyCode(USER_ID, "USD")).thenReturn(true);

        assertStatus(HttpStatus.CONFLICT, () -> service.createAccount(USER_ID, "USD"));

        verify(accountRepository, never()).saveAndFlush(any(Account.class));
    }

    @Test
    void getAccountMapsRepositoryOrderAndRejectsMissingUser() {
        UUID olderId = UUID.randomUUID();
        Account newest = account(ACCOUNT_ID, "USD");
        Account older = account(olderId, "EUR");
        when(accountRepository.findByOwnerUserIdOrderByCreatedAtDesc(USER_ID))
                .thenReturn(List.of(newest, older));

        List<AccountResponse> responses = service.getAccount(USER_ID);

        assertEquals(List.of(ACCOUNT_ID, olderId), responses.stream().map(AccountResponse::id).toList());
        assertEquals(List.of("USD", "EUR"), responses.stream().map(AccountResponse::currencyCode).toList());
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.getAccount(null));
        verify(accountRepository).findByOwnerUserIdOrderByCreatedAtDesc(USER_ID);
    }

    @Test
    void getAccountForUserReturnsOwnedAccountAndRejectsMissingOrForeignAccounts() {
        Account owned = account(ACCOUNT_ID, "USD");
        when(accountRepository.findByIdAndOwnerUserId(ACCOUNT_ID, USER_ID))
                .thenReturn(Optional.of(owned), Optional.empty());

        assertEquals(ACCOUNT_ID, service.getAccountForUser(USER_ID, ACCOUNT_ID).id());
        assertStatus(HttpStatus.NOT_FOUND, () -> service.getAccountForUser(USER_ID, ACCOUNT_ID));
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.getAccountForUser(null, ACCOUNT_ID));
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.getAccountForUser(USER_ID, null));
    }

    @Test
    void getBalanceForUserReturnsBalanceOnlyAfterOwnershipCheck() {
        when(accountRepository.findByIdAndOwnerUserId(ACCOUNT_ID, USER_ID))
                .thenReturn(Optional.of(Account.customer(USER_ID, "USD")));
        when(balanceRepository.findBalanceByAccountId(ACCOUNT_ID)).thenReturn(Optional.of(balanceRow));
        when(balanceRow.getAccountId()).thenReturn(ACCOUNT_ID);
        when(balanceRow.getCurrencyCode()).thenReturn("USD");
        when(balanceRow.getPostedBalanceMinor()).thenReturn(1000L);
        when(balanceRow.getReservedMinor()).thenReturn(250L);
        when(balanceRow.getAvailableMinor()).thenReturn(750L);

        BalanceResponse response = service.getBalanceForUser(USER_ID, ACCOUNT_ID);

        assertEquals(ACCOUNT_ID, response.accountId());
        assertEquals("USD", response.currencyCode());
        assertEquals(1000L, response.postedBalanceMinor());
        assertEquals(250L, response.reservedMinor());
        assertEquals(750L, response.availableMinor());
        var order = org.mockito.Mockito.inOrder(accountRepository, balanceRepository);
        order.verify(accountRepository).findByIdAndOwnerUserId(ACCOUNT_ID, USER_ID);
        order.verify(balanceRepository).findBalanceByAccountId(ACCOUNT_ID);
    }

    @Test
        void getBalanceForUserRejectsUnownedAccountWithoutReadingBalance() {
        assertStatus(HttpStatus.NOT_FOUND, () -> service.getBalanceForUser(USER_ID, ACCOUNT_ID));
        verifyNoInteractions(balanceRepository);
    }

    @Test
    void getBalanceForUserReportsMissingBalance() {
        when(accountRepository.findByIdAndOwnerUserId(ACCOUNT_ID, USER_ID))
                .thenReturn(Optional.of(Account.customer(USER_ID, "USD")));

        assertStatus(HttpStatus.NOT_FOUND, () -> service.getBalanceForUser(USER_ID, ACCOUNT_ID));
        verify(balanceRepository).findBalanceByAccountId(ACCOUNT_ID);
    }

    @Test
    void assertOwnershipRejectsMissingIdsBeforeRepositoryAccess() {
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.assertOwnership(null, ACCOUNT_ID));
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.assertOwnership(USER_ID, null));
        verifyNoInteractions(accountRepository);
    }

    private static Account account(UUID id, String currency) {
        Account account = org.mockito.Mockito.mock(Account.class);
        when(account.getId()).thenReturn(id);
        when(account.getCurrencyCode()).thenReturn(currency);
        when(account.getAccountType()).thenReturn(Account.AccountType.CUSTOMER);
        when(account.getCreatedAt()).thenReturn(CREATED_AT);
        return account;
    }

    private static void assertStatus(HttpStatus status, org.junit.jupiter.api.function.Executable action) {
        ResponseStatusException exception = assertThrows(ResponseStatusException.class, action);
        assertEquals(status, exception.getStatusCode());
        assertTrue(exception.getReason() != null && !exception.getReason().isBlank());
    }
}

package com.sentinelpay.backend.account.service;

import com.sentinelpay.backend.PostgresIntegrationTestSupport;
import com.sentinelpay.backend.account.dto.AccountResponse;
import com.sentinelpay.backend.account.dto.BalanceResponse;
import com.sentinelpay.backend.user.entity.User;
import com.sentinelpay.backend.user.service.UserService;
import org.apache.coyote.BadRequestException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
@Transactional
class AccountServiceIntegrationTests extends PostgresIntegrationTestSupport {

    @Autowired private AccountService accountService;
    @Autowired private UserService userService;

    @Test
    void createsListsAndReadsOnlyOwnedAccounts() throws BadRequestException {
        User owner = createUser();
        User other = createUser();

        AccountResponse usd = accountService.createAccount(owner.getId(), " usd ");
        AccountResponse eur = accountService.createAccount(owner.getId(), "EUR");
        accountService.createAccount(other.getId(), "USD");

        List<AccountResponse> mine = accountService.getAccount(owner.getId());
        assertEquals(2, mine.size());
        assertEquals(List.of(eur.id(), usd.id()), mine.stream().map(AccountResponse::id).toList());
        assertEquals("USD", accountService.getAccountForUser(owner.getId(), usd.id()).currencyCode());

        BalanceResponse balance = accountService.getBalanceForUser(owner.getId(), usd.id());
        assertEquals(usd.id(), balance.accountId());
        assertEquals("USD", balance.currencyCode());
        assertEquals(0, balance.postedBalanceMinor());
        assertEquals(0, balance.reservedMinor());
        assertEquals(0, balance.availableMinor());

        assertStatus(HttpStatus.BAD_REQUEST,
                () -> accountService.getAccountForUser(other.getId(), usd.id()));
        assertStatus(HttpStatus.BAD_REQUEST,
                () -> accountService.getBalanceForUser(other.getId(), usd.id()));
    }

    @Test
    void rejectsDuplicateCurrencyForTheSameOwner() throws BadRequestException {
        UUID ownerId = createUser().getId();
        accountService.createAccount(ownerId, "LKR");

        assertStatus(HttpStatus.BAD_REQUEST,
                () -> accountService.createAccount(ownerId, " lkr "));
        assertEquals(1, accountService.getAccount(ownerId).size());
    }

    private User createUser() throws BadRequestException {
        return userService.createUser("account-" + UUID.randomUUID() + "@example.com", "test-password");
    }

    private static void assertStatus(HttpStatus expected, org.junit.jupiter.api.function.Executable action) {
        assertEquals(expected, assertThrows(ResponseStatusException.class, action).getStatusCode());
    }
}

package com.sentinelpay.backend.account.entity;

import com.sentinelpay.backend.PostgresIntegrationTestSupport;
import com.sentinelpay.backend.TestPasswordEncoderConfiguration;
import com.sentinelpay.backend.account.enums.AccountType;
import com.sentinelpay.backend.user.entity.User;
import com.sentinelpay.backend.user.service.UserService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.PersistenceException;
import org.apache.coyote.BadRequestException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
@Import(TestPasswordEncoderConfiguration.class)
@Transactional
class AccountIntegrationTests extends PostgresIntegrationTestSupport {

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private UserService userService;

    @Test
    void customerAccountPersistsWithOwnerNormalizedCurrencyAndCreationTime() throws BadRequestException {
        User owner = createOwner();
        Account account = Account.customerAccount(owner.getId(), "usd");

        entityManager.persist(account);
        entityManager.flush();
        UUID accountId = account.getId();
        entityManager.clear();

        Account persisted = entityManager.find(Account.class, accountId);
        assertNotNull(persisted);
        assertEquals(owner.getId(), persisted.getOwnerUserId());
        assertEquals(AccountType.CUSTOMER, persisted.getAccountType());
        assertEquals("USD", persisted.getCurrencyCode());
        assertNotNull(persisted.getCreatedAt());
    }

    @Test
    void systemAccountPersistsWithoutOwner() {
        Account account = Account.systemAccount("eur");

        entityManager.persist(account);
        entityManager.flush();
        UUID accountId = account.getId();
        entityManager.clear();

        Account persisted = entityManager.find(Account.class, accountId);
        assertNotNull(persisted);
        assertNull(persisted.getOwnerUserId());
        assertEquals(AccountType.SYSTEM, persisted.getAccountType());
        assertEquals("EUR", persisted.getCurrencyCode());
        assertNotNull(persisted.getCreatedAt());
    }

    @Test
    void factoriesRejectMissingOwnerAndInvalidCurrency() {
        UUID ownerId = UUID.randomUUID();

        assertThrows(NullPointerException.class, () -> Account.customerAccount(null, "USD"));
        assertThrows(IllegalArgumentException.class, () -> Account.customerAccount(ownerId, null));
        assertThrows(IllegalArgumentException.class, () -> Account.systemAccount("US"));
        assertThrows(IllegalArgumentException.class, () -> Account.systemAccount("U1D"));
        assertThrows(IllegalArgumentException.class, () -> Account.systemAccount("usd "));
    }

    @Test
    void databaseRejectsDuplicateCustomerCurrencyForSameOwner() throws BadRequestException {
        UUID ownerId = createOwner().getId();
        entityManager.persist(Account.customerAccount(ownerId, "USD"));
        entityManager.flush();

        entityManager.persist(Account.customerAccount(ownerId, "usd"));

        assertThrows(PersistenceException.class, entityManager::flush);
    }

    @Test
    void differentOwnersCanHaveAccountsInSameCurrency() throws BadRequestException {
        UUID firstOwnerId = createOwner().getId();
        UUID secondOwnerId = createOwner().getId();

        entityManager.persist(Account.customerAccount(firstOwnerId, "LKR"));
        entityManager.persist(Account.customerAccount(secondOwnerId, "LKR"));
        entityManager.flush();
    }

    @Test
    void databaseRejectsDuplicateSystemCurrency() {
        // The schema seeds one LKR system account.
        entityManager.persist(Account.systemAccount("LKR"));

        assertThrows(PersistenceException.class, entityManager::flush);
    }

    private User createOwner() throws BadRequestException {
        return userService.createUser("owner-" + UUID.randomUUID() + "@example.com", "test-password");
    }
}

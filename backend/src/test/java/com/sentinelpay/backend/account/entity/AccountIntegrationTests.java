package com.sentinelpay.backend.account.entity;

import com.sentinelpay.backend.PostgresIntegrationTestSupport;
import com.sentinelpay.backend.TestPasswordEncoderConfiguration;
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
        Account account = Account.customer(owner.getId(), "usd");

        entityManager.persist(account);
        entityManager.flush();
        UUID accountId = account.getId();
        entityManager.clear();

        Account persisted = entityManager.find(Account.class, accountId);
        assertNotNull(persisted);
        assertEquals(owner.getId(), persisted.getOwnerUserId());
        assertEquals(Account.AccountType.CUSTOMER, persisted.getAccountType());
        assertEquals("USD", persisted.getCurrencyCode());
        assertNotNull(persisted.getCreatedAt());
    }

    @Test
    void systemAccountPersistsWithoutOwner() {
        Account account = Account.system("eur");

        entityManager.persist(account);
        entityManager.flush();
        UUID accountId = account.getId();
        entityManager.clear();

        Account persisted = entityManager.find(Account.class, accountId);
        assertNotNull(persisted);
        assertNull(persisted.getOwnerUserId());
        assertEquals(Account.AccountType.SYSTEM, persisted.getAccountType());
        assertEquals("EUR", persisted.getCurrencyCode());
        assertNotNull(persisted.getCreatedAt());
    }

    @Test
    void factoriesRejectMissingOwnerAndInvalidCurrency() {
        UUID ownerId = UUID.randomUUID();

        assertThrows(IllegalArgumentException.class, () -> Account.customer(null, "USD"));
        assertThrows(IllegalArgumentException.class, () -> Account.customer(ownerId, null));
        assertThrows(IllegalArgumentException.class, () -> Account.system("US"));
        assertThrows(IllegalArgumentException.class, () -> Account.system("U1D"));
        assertThrows(IllegalArgumentException.class, () -> Account.system("usd "));
    }

    @Test
    void databaseRejectsDuplicateCustomerCurrencyForSameOwner() throws BadRequestException {
        UUID ownerId = createOwner().getId();
        entityManager.persist(Account.customer(ownerId, "USD"));
        entityManager.flush();

        entityManager.persist(Account.customer(ownerId, "usd"));

        assertThrows(PersistenceException.class, entityManager::flush);
    }

    @Test
    void differentOwnersCanHaveAccountsInSameCurrency() throws BadRequestException {
        UUID firstOwnerId = createOwner().getId();
        UUID secondOwnerId = createOwner().getId();

        entityManager.persist(Account.customer(firstOwnerId, "LKR"));
        entityManager.persist(Account.customer(secondOwnerId, "LKR"));
        entityManager.flush();
    }

    @Test
    void databaseRejectsDuplicateSystemCurrency() {
        // The schema seeds one LKR system account.
        entityManager.persist(Account.system("LKR"));

        assertThrows(PersistenceException.class, entityManager::flush);
    }

    private User createOwner() throws BadRequestException {
        return userService.createUser("owner-" + UUID.randomUUID() + "@example.com", "test-password");
    }
}

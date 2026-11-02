package com.sentinelpay.backend.account.entity;

import com.sentinelpay.backend.account.enums.AccountType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "accounts")
public class Account {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "owner_user_id", updatable = false)
    private UUID ownerUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "account_type", nullable = false, length = 12, updatable = false)
    private AccountType accountType;

    @Column(name = "currency_code", nullable = false, length = 3,
            columnDefinition = "char(3)", updatable = false)
    private String currencyCode;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected Account() {
    }

    // factories
    public static Account customerAccount(UUID ownerUserId, String currencyCode) {
        Objects.requireNonNull(ownerUserId, "ownerUserId");
        Account a = new Account();
        a.ownerUserId = ownerUserId;
        a.accountType = AccountType.CUSTOMER;
        a.currencyCode = normaliseCurrency(currencyCode);
        return a;
    }

    public static Account systemAccount(String currencyCode) {
        Account a = new Account();
        a.ownerUserId = null;
        a.accountType = AccountType.SYSTEM;
        a.currencyCode = normaliseCurrency(currencyCode);
        return a;
    }

    // ------------------------------------------------------------------ lifecycle

    @PrePersist
    void prePersist() {
        if (createdAt == null) {
            createdAt = OffsetDateTime.now(ZoneOffset.UTC);
        }
        if (currencyCode != null) {
            currencyCode = normaliseCurrency(currencyCode);
        }
        assertOwnerInvariant();
    }

    // ------------------------------------------------------------------ getters

    public UUID getId() {
        return id;
    }

    public UUID getOwnerUserId() {
        return ownerUserId;
    }

    public AccountType getAccountType() {
        return accountType;
    }

    public String getCurrencyCode() {
        return currencyCode;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    // helpers

    private static String normaliseCurrency(String code) {
        if (code == null || code.length() != 3) {
            throw new IllegalArgumentException("currencyCode must be a 3-letter ISO code");
        }
        String upper = code.toUpperCase(Locale.ROOT);
        if (!upper.matches("[A-Z]{3}")) {
            throw new IllegalArgumentException("currencyCode must match ^[A-Z]{3}$: " + code);
        }
        return upper;
    }

    private void assertOwnerInvariant() {
        boolean isCustomer = accountType == AccountType.CUSTOMER;
        if (isCustomer && ownerUserId == null) {
            throw new IllegalStateException("CUSTOMER account must have an owner");
        }
        if (!isCustomer && ownerUserId != null) {
            throw new IllegalStateException("SYSTEM account must not have an owner");
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Account other)) return false;
        return id != null && id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
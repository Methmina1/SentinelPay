package com.sentinelpay.backend.account.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

@Entity
@Table(name = "accounts")
public class Account {

    public enum AccountType {
        CUSTOMER, SYSTEM
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "owner_user_id", updatable = false)
    private UUID ownerUserId;

    @Enumerated(EnumType.STRING)
    @Column(
            name = "account_type",
            nullable = false,
            length = 12,
            updatable = false
    )
    private AccountType accountType;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(
            name = "currency_code",
            nullable = false,
            columnDefinition = "char(3)",
            updatable = false
    )
    private String currencyCode;

    @CreationTimestamp
    @Column(
            name = "created_at",
            nullable = false,
            updatable = false
    )
    private Instant createdAt;

    protected Account() {
        // Required by JPA
    }

    private Account(
            UUID ownerUserId,
            AccountType accountType,
            String currencyCode
    ) {
        this.ownerUserId = ownerUserId;
        this.accountType = accountType;
        this.currencyCode = currencyCode;
    }

    public static Account customer(
            UUID ownerUserId,
            String currencyCode
    ) {
        if (ownerUserId == null) {
            throw new IllegalArgumentException(
                    "A customer account must have an owner"
            );
        }

        return new Account(
                ownerUserId,
                AccountType.CUSTOMER,
                normalizeCurrencyCode(currencyCode)
        );
    }

    public static Account system(String currencyCode) {
        return new Account(null, AccountType.SYSTEM, normalizeCurrencyCode(currencyCode));
    }

    private static String normalizeCurrencyCode(String currencyCode) {
        if (currencyCode == null) {
            throw new IllegalArgumentException("Currency code is required");
        }
        String normalized = currencyCode.trim().toUpperCase(Locale.ROOT);
        if (!normalized.matches("[A-Z]{3}")) {
            throw new IllegalArgumentException("Currency code must be three letters");
        }
        return normalized;
    }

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

    public Instant getCreatedAt() {
        return createdAt;
    }
}

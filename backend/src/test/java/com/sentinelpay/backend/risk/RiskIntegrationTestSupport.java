package com.sentinelpay.backend.risk;

import com.sentinelpay.backend.PostgresIntegrationTestSupport;
import com.sentinelpay.backend.account.repository.AccountBalanceRepository;
import com.sentinelpay.backend.ledger.services.LedgerService;
import com.sentinelpay.backend.risk.config.RiskProperties;
import com.sentinelpay.backend.security.JwtService;
import com.sentinelpay.backend.transfer.dto.TransferRequest;
import com.sentinelpay.backend.transfer.service.TransferService;
import com.sentinelpay.backend.user.repository.UserRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/** Shared real-PostgreSQL fixtures and reversible risk configuration overrides. */
@SpringBootTest
@AutoConfigureMockMvc
public abstract class RiskIntegrationTestSupport extends PostgresIntegrationTestSupport {

    private static final AtomicInteger CURRENCY_SEQUENCE = new AtomicInteger();

    @Autowired protected TransferService transferService;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected TransactionTemplate transactions;
    @Autowired protected LedgerService ledgerService;
    @Autowired protected AccountBalanceRepository balances;
    @Autowired protected RiskProperties riskProperties;
    @Autowired protected MockMvc mvc;
    @Autowired protected UserRepository userRepository;
    @Autowired protected JwtService jwtService;

    private final Map<String, Long> addedThresholds = new HashMap<>();
    private Integer originalMaxWindow1;
    private Long originalTotalWindow2Minor;
    private BigDecimal originalRapidDrainRatio;

    @BeforeEach
    void captureRiskConfiguration() {
        originalMaxWindow1 = riskProperties.getVelocity().getMaxTransfersWindow1();
        originalTotalWindow2Minor = riskProperties.getVelocity().getTotalAmountWindow2Minor();
        originalRapidDrainRatio = riskProperties.getRapidDrain().getRatio();
    }

    @AfterEach
    void restoreRiskConfiguration() {
        addedThresholds.keySet().forEach(key ->
                riskProperties.getNewRecipient().getLargeTransferThresholdMinor().remove(key));
        addedThresholds.clear();
        riskProperties.getVelocity().setMaxTransfersWindow1(originalMaxWindow1);
        riskProperties.getVelocity().setTotalAmountWindow2Minor(originalTotalWindow2Minor);
        riskProperties.getRapidDrain().setRatio(originalRapidDrainRatio);
    }

    protected void thresholdFor(String currency, long thresholdMinor) {
        String key = currency.toUpperCase();
        addedThresholds.putIfAbsent(key,
                riskProperties.getNewRecipient().getLargeTransferThresholdMinor().get(key));
        riskProperties.getNewRecipient().getLargeTransferThresholdMinor().put(key, thresholdMinor);
    }

    protected static String uniqueCurrency() {
        int value = CURRENCY_SEQUENCE.getAndIncrement();
        return "K" + (char) ('A' + (value / 26) % 26) + (char) ('A' + value % 26);
    }

    protected UUID user(String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users(id, email, password_hash, role, status)
                VALUES (?, ?, 'test-hash', 'CUSTOMER', ?)
                """, id, "risk-" + id + "@example.com", status);
        return id;
    }

    protected UUID customerAccount(UUID ownerUserId, String currency) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO accounts(id, owner_user_id, account_type, currency_code)
                VALUES (?, ?, 'CUSTOMER', ?)
                """, id, ownerUserId, currency);
        return id;
    }

    protected UUID systemAccount(String currency) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO accounts(id, account_type, currency_code)
                VALUES (?, 'SYSTEM', ?)
                """, id, currency);
        return id;
    }

    protected void credit(UUID systemAccount, UUID account, long amountMinor) {
        UUID deposit = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO transfers
                    (id, sender_account_id, recipient_account_id, amount_minor, transfer_kind)
                VALUES (?, ?, ?, ?, 'SIMULATED_DEPOSIT')
                """, deposit, systemAccount, account, amountMinor);

        transactions.executeWithoutResult(status -> {
            jdbc.update("""
                    UPDATE transfers SET status = 'COMPLETED', completed_at = now()
                    WHERE id = ?
                    """, deposit);
            ledgerService.postOriginalTransfer(deposit, systemAccount, account, amountMinor);
        });
    }

    /** Inserts a historical COMPLETED or REVERSED wallet transfer with an explicit creation time. */
    protected UUID completedWalletTransfer(
            UUID sender,
            UUID recipient,
            long amountMinor,
            Instant createdAt,
            String status
    ) {
        UUID id = UUID.randomUUID();
        transactions.executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO transfers
                        (id, sender_account_id, recipient_account_id, amount_minor,
                         transfer_kind, status, created_at, completed_at)
                    VALUES (?, ?, ?, ?, 'WALLET_TRANSFER', 'REQUESTED', ?, NULL)
                    """, id, sender, recipient, amountMinor, Timestamp.from(createdAt));
            jdbc.update("""
                    UPDATE transfers SET status = ?, completed_at = ? WHERE id = ?
                    """, status, Timestamp.from(createdAt.plusSeconds(1)), id);
            ledgerService.postOriginalTransfer(id, sender, recipient, amountMinor);
            if ("REVERSED".equals(status)) {
                ledgerService.postReversal(id);
            }
        });
        return id;
    }

    /** Inserts a transfer that must not count as completed historical activity. */
    protected UUID nonQualifyingTransfer(
            UUID sender,
            UUID recipient,
            long amountMinor,
            Instant createdAt,
            String status
    ) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO transfers
                    (id, sender_account_id, recipient_account_id, amount_minor,
                     transfer_kind, status, created_at, completed_at)
                VALUES (?, ?, ?, ?, 'WALLET_TRANSFER', ?, ?, NULL)
                """, id, sender, recipient, amountMinor, status, Timestamp.from(createdAt));
        return id;
    }

    protected long available(UUID accountId) {
        return balances.findBalanceByAccountId(accountId).orElseThrow().getAvailableMinor();
    }

    protected long posted(UUID accountId) {
        return balances.findBalanceByAccountId(accountId).orElseThrow().getPostedBalanceMinor();
    }

    protected int count(String sql, Object... arguments) {
        Integer result = jdbc.queryForObject(sql, Integer.class, arguments);
        return result == null ? 0 : result;
    }

    protected TransferRequest request(UUID sender, UUID recipient, long amountMinor) {
        return new TransferRequest(sender, recipient, amountMinor);
    }

    protected List<String> factorCodes(UUID transferId) {
        return jdbc.queryForList("""
                SELECT f.factor_code
                FROM risk_factors f
                JOIN risk_assessments a ON a.id = f.risk_assessment_id
                WHERE a.transfer_id = ?
                ORDER BY f.factor_rank ASC
                """, String.class, transferId);
    }

    protected List<String> auditDetailsFor(UUID transferId) {
        return jdbc.queryForList(
                "SELECT details FROM audit_events WHERE transfer_id = ? ORDER BY created_at ASC",
                String.class,
                transferId
        );
    }

    protected String bearer(UUID userId) {
        return "Bearer " + jwtService.generateAccessToken(
                userRepository.findById(userId).orElseThrow());
    }

    protected record Csrf(String token, Cookie cookie) {
    }

    protected Csrf csrf() throws Exception {
        MvcResult result = mvc.perform(get("/api/auth/csrf"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").exists())
                .andReturn();
        String body = result.getResponse().getContentAsString();
        String token = body.split("\"token\":\"")[1].split("\"")[0];
        return new Csrf(token, result.getResponse().getCookie("XSRF-TOKEN"));
    }

    protected static List<UUID> actorIdsOf(List<Object> results) {
        List<UUID> ids = new ArrayList<>();
        results.forEach(result -> {
            if (result instanceof TransferService.TransferCommandResult command) {
                ids.add(command.response().id());
            }
        });
        return ids;
    }
}

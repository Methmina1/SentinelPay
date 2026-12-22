package com.sentinelpay.backend.risk;

import com.sentinelpay.backend.risk.repository.RiskFeatureRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Data-leakage, HTTP security and end-to-end scenario 8 verification (P1–P5). */
class RiskSecurityAuditIntegrationTests extends RiskIntegrationTestSupport {

    private static final String[] INTERNAL_TERMS = {
            "score", "importance", "explanation", "factorCode", "factorRank",
            "threshold", "RULES_ONLY", "STEP_UP", "PENDING_REVIEW", "modelVersion"
    };

    @Autowired private RiskFeatureRepository features;
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    @Test
    void p1FeatureQueriesAreParameterisedAndIsolatedPerSender() {
        String currency = uniqueCurrency();
        UUID actorA = user("ACTIVE");
        UUID actorB = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID senderA = customerAccount(actorA, currency);
        UUID senderB = customerAccount(actorB, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, senderA, 50_000_000);
        credit(system, senderB, 50_000_000);

        Instant reference = Instant.now();
        for (int i = 0; i < 4; i++) {
            completedWalletTransfer(senderA, recipient, 1_000,
                    reference.minusSeconds(600 + i * 60), "COMPLETED");
        }
        completedWalletTransfer(senderB, recipient, 500_000,
                reference.minusSeconds(300), "COMPLETED");

        UUID currentA = nonQualifyingTransfer(senderA, recipient, 1_000, reference, "REQUESTED");
        var statsA = features.historicalOutgoing(senderA, reference, Duration.ofDays(30), currentA);
        var windowA = features.outgoingInWindow(
                senderA, reference.minus(Duration.ofMinutes(5)), reference, currentA);
        var statsB = features.historicalOutgoing(senderB, reference, Duration.ofDays(30), currentA);

        assertEquals(4L, statsA.count());
        assertEquals(0, new BigDecimal("1000").compareTo(statsA.averageAmountMinor()));
        assertEquals(0L, windowA.count());
        assertEquals(1L, statsB.count());
        assertEquals(0, new BigDecimal("500000").compareTo(statsB.averageAmountMinor()));
    }

    @Test
    void p2CustomerCannotSupplyRiskScoreOrDecisionOverHttp() throws Exception {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 100_000);
        riskProperties.getRapidDrain().setRatio(new BigDecimal("0.01"));
        Csrf csrf = csrf();
        String key = "inject-" + UUID.randomUUID();
        String body = """
                {
                  "senderAccountId": "%s",
                  "recipientAccountId": "%s",
                  "amountMinor": 1000,
                  "score": 0.0000,
                  "decision": "ALLOW",
                  "riskFactors": [],
                  "scoringSource": "RULES_ONLY"
                }
                """.formatted(sender, recipient);

        String response = mvc.perform(post("/api/transfers")
                        .header("Authorization", bearer(actor))
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING_VERIFICATION"))
                .andReturn().getResponse().getContentAsString();

        String transferId = response.split("\"id\":\"")[1].split("\"")[0];
        assertEquals("PENDING_VERIFICATION", jdbc.queryForObject(
                "SELECT status FROM transfers WHERE id = ?::uuid", String.class, transferId));
        assertEquals(new BigDecimal("0.2500"), jdbc.queryForObject(
                "SELECT score FROM risk_assessments WHERE transfer_id = ?::uuid",
                BigDecimal.class, transferId));
        assertEquals("STEP_UP", jdbc.queryForObject(
                "SELECT decision FROM risk_assessments WHERE transfer_id = ?::uuid",
                String.class, transferId));
        assertEquals(1, count("SELECT count(*) FROM account_holds WHERE transfer_id = ?::uuid", transferId));
        assertEquals(0, count("SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?::uuid", transferId));
        assertNoInternalTerms(response);
    }

    @Test
    void p3CustomerEndpointsAndBlockedResponseNeverLeakInternalRiskData() throws Exception {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 2_000);
        riskProperties.getVelocity().setMaxTransfersWindow1(0);
        riskProperties.getRapidDrain().setRatio(new BigDecimal("0.01"));
        thresholdFor(currency, 100);
        Csrf csrf = csrf();
        String key = "block-http-" + UUID.randomUUID();
        String body = "{\"senderAccountId\":\"" + sender
                + "\",\"recipientAccountId\":\"" + recipient + "\",\"amountMinor\":1000}";

        String blocked = mvc.perform(post("/api/transfers")
                        .header("Authorization", bearer(actor))
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.status").value("BLOCKED"))
                .andReturn().getResponse().getContentAsString();
        assertNoInternalTerms(blocked);

        String transferId = blocked.split("\"id\":\"")[1].split("\"")[0];
        String single = mvc.perform(get("/api/transfers/" + transferId)
                        .header("Authorization", bearer(actor)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertNoInternalTerms(single);

        String page = mvc.perform(get("/api/transfers")
                        .header("Authorization", bearer(actor)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertNoInternalTerms(page);

        String accounts = mvc.perform(get("/api/v1/accounts/me")
                        .header("Authorization", bearer(actor)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertNoInternalTerms(accounts);

        // Internal audit retains the decision context while respecting transfer/case XOR.
        assertEquals(1, count("SELECT count(*) FROM audit_events "
                + "WHERE transfer_id = ?::uuid AND case_id IS NULL AND event_type = 'RISK_DECISION'", transferId));
        assertTrue(auditDetailsFor(UUID.fromString(transferId)).get(0).contains("decision=BLOCK"));
        assertEquals("0.8500", jdbc.queryForObject(
                "SELECT score::text FROM risk_assessments WHERE transfer_id = ?::uuid",
                String.class, transferId));
    }

    @Test
    void p4NoPublicRiskEndpointsAndAuthenticationIsEnforced() throws Exception {
        boolean riskEndpointFound = handlerMapping.getHandlerMethods().keySet().stream()
                .flatMap(info -> info.getPatternValues().stream())
                .anyMatch(path -> path.toLowerCase().contains("risk"));
        assertFalse(riskEndpointFound, "Risk engine must not expose public HTTP endpoints");

        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        Csrf csrf = csrf();
        String body = "{\"senderAccountId\":\"" + sender
                + "\",\"recipientAccountId\":\"" + sender + "\",\"amountMinor\":100}";

        mvc.perform(post("/api/transfers")
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", "unauth-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());

        mvc.perform(post("/api/risk/assess")
                        .header("Authorization", bearer(actor))
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isNotFound());
        assertTrue(system != null);
    }

    @Test
    void p5OwnershipAndDisabledActorRestrictionsRemainEnforced() throws Exception {
        String currency = uniqueCurrency();
        UUID owner = user("ACTIVE");
        UUID attacker = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(owner, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 100_000);
        Csrf csrf = csrf();
        String body = "{\"senderAccountId\":\"" + sender
                + "\",\"recipientAccountId\":\"" + recipient + "\",\"amountMinor\":1000}";

        mvc.perform(post("/api/transfers")
                        .header("Authorization", bearer(attacker))
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", "owner-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());

        assertEquals(0, count("""
                SELECT count(*) FROM risk_assessments a
                JOIN transfers t ON t.id = a.transfer_id
                JOIN accounts acc ON acc.id = t.sender_account_id
                WHERE acc.owner_user_id = ?
                """, owner));
        assertEquals(100_000L, available(sender));
    }

    @Test
    void scenario8HttpEndToEndStepUpReplayAndSafePersistence() throws Exception {
        String currency = uniqueCurrency();
        UUID actor = user("ACTIVE");
        UUID recipientOwner = user("ACTIVE");
        UUID system = systemAccount(currency);
        UUID sender = customerAccount(actor, currency);
        UUID recipient = customerAccount(recipientOwner, currency);
        credit(system, sender, 100_000);
        Instant reference = Instant.now();
        for (int i = 0; i < 5; i++) {
            completedWalletTransfer(sender, recipient, 1_000,
                    reference.minusSeconds(3600 + i * 60), "COMPLETED");
        }
        Csrf csrf = csrf();
        String key = "e2e-" + UUID.randomUUID();
        String body = "{\"senderAccountId\":\"" + sender
                + "\",\"recipientAccountId\":\"" + recipient + "\",\"amountMinor\":50000}";

        String first = mvc.perform(post("/api/transfers")
                        .header("Authorization", bearer(actor))
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING_VERIFICATION"))
                .andReturn().getResponse().getContentAsString();
        String transferId = first.split("\"id\":\"")[1].split("\"")[0];

        String replay = mvc.perform(post("/api/transfers")
                        .header("Authorization", bearer(actor))
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING_VERIFICATION"))
                .andReturn().getResponse().getContentAsString();

        assertEquals(first, replay);
        UUID id = UUID.fromString(transferId);
        assertEquals(1, count("SELECT count(*) FROM risk_assessments WHERE transfer_id = ?", id));
        assertEquals(new BigDecimal("0.2500"), jdbc.queryForObject(
                "SELECT score FROM risk_assessments WHERE transfer_id = ?", BigDecimal.class, id));
        assertEquals("STEP_UP", jdbc.queryForObject(
                "SELECT decision FROM risk_assessments WHERE transfer_id = ?", String.class, id));
        assertEquals(1, count("SELECT count(*) FROM account_holds "
                + "WHERE transfer_id = ? AND status = 'ACTIVE' AND closed_at IS NULL", id));
        assertEquals(0, count("SELECT count(*) FROM cases WHERE transfer_id = ?", id));
        assertEquals(0, count("SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?", id));
        assertEquals(95_000L, posted(sender));
        assertEquals(45_000L, available(sender));
        assertEquals(1, count("SELECT count(*) FROM audit_events "
                + "WHERE transfer_id = ? AND event_type = 'RISK_DECISION'", id));
        assertNoInternalTerms(first);
    }

    private void assertNoInternalTerms(String json) {
        for (String term : INTERNAL_TERMS) {
            assertFalse(json.contains(term), "Customer response leaked internal term: " + term + " -> " + json);
        }
    }
}

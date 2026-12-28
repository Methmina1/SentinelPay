package com.sentinelpay.backend.review;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B: analyst case details, 404 handling and customer data-leakage protection. */
class ReviewDetailsIntegrationTests extends ReviewIntegrationTestSupport {

    @Test
    void analystCanInspectCaseTransferRiskAssessmentFactorsAndHold() throws Exception {
        UUID analyst = reviewer("ANALYST", "ACTIVE");
        ReviewFixture fixture = reviewFixture(1_250_000L, Instant.now());

        JsonNode body = json(getAs(analyst, "/api/reviews/" + fixture.caseId())
                .andExpect(status().isOk()));

        JsonNode reviewCase = body.get("reviewCase");
        assertEquals(fixture.caseId().toString(), reviewCase.get("caseId").asText());
        assertEquals(fixture.transferId().toString(), reviewCase.get("transferId").asText());
        assertEquals("OPEN", reviewCase.get("caseStatus").asText());
        assertTrue(reviewCase.get("assignedUserId").isNull());
        assertTrue(reviewCase.get("resolvedAt").isNull());

        JsonNode transfer = body.get("transfer");
        assertEquals(fixture.transferId().toString(), transfer.get("id").asText());
        assertEquals(1_250_000L, transfer.get("amountMinor").asLong());
        assertEquals(fixture.currency(), transfer.get("currencyCode").asText());
        assertEquals("PENDING_REVIEW", transfer.get("status").asText());
        assertTrue(transfer.get("completedAt").isNull());

        JsonNode assessment = body.get("latestAssessment");
        assertEquals(0.6000, assessment.get("score").asDouble(), 0.00001);
        assertEquals("HOLD", assessment.get("decision").asText());
        assertEquals("RULES_ONLY", assessment.get("scoringSource").asText());
        assertTrue(assessment.get("modelVersion").isNull());
        JsonNode factors = assessment.get("factors");
        assertEquals(2, factors.size());
        assertEquals(1, factors.get(0).get("factorRank").asInt());
        assertEquals("HIGH_TRANSFER_VELOCITY", factors.get(0).get("factorCode").asText());
        assertEquals(2, factors.get(1).get("factorRank").asInt());
        assertEquals("NEW_RECIPIENT_LARGE_AMOUNT", factors.get(1).get("factorCode").asText());

        JsonNode hold = body.get("hold");
        assertEquals(fixture.holdId().toString(), hold.get("id").asText());
        assertEquals("ACTIVE", hold.get("status").asText());
        assertTrue(hold.get("closedAt").isNull());
    }

    @Test
    void nonexistentCaseReturns404() throws Exception {
        UUID analyst = reviewer("ANALYST", "ACTIVE");
        getAs(analyst, "/api/reviews/" + UUID.randomUUID())
                .andExpect(status().isNotFound());
    }

    @Test
    void customerCannotViewReviewDetails() throws Exception {
        UUID customer = user("ACTIVE");
        ReviewFixture fixture = reviewFixture();
        getAs(customer, "/api/reviews/" + fixture.caseId())
                .andExpect(status().isForbidden());
    }

    @Test
    void customerFacingTransferEndpointsDoNotExposeInternalRiskDetails() throws Exception {
        ReviewFixture fixture = reviewFixture();
        UUID customer = fixture.customerId();

        String single = getAs(customer, "/api/transfers/" + fixture.transferId())
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String list = getAs(customer, "/api/transfers")
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        for (String response : new String[]{single, list}) {
            assertFalse(response.contains("HIGH_TRANSFER_VELOCITY"));
            assertFalse(response.contains("NEW_RECIPIENT_LARGE_AMOUNT"));
            assertFalse(response.contains("riskAssessment"));
            assertFalse(response.contains("0.6000"));
            assertFalse(response.contains("RULES_ONLY"));
        }
    }
}

package com.sentinelpay.backend.review;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A: OPEN review queue, sorting, pagination and role restrictions. */
class ReviewQueueIntegrationTests extends ReviewIntegrationTestSupport {

    @Test
    void analystCanRetrieveOpenCasesNewestFirstWithoutCustomerPii() throws Exception {
        UUID analyst = reviewer("ANALYST", "ACTIVE");
        ReviewFixture older = reviewFixture(1_000_000L, Instant.now().minusSeconds(60));
        ReviewFixture newer = reviewFixture(2_000_000L, Instant.now());

        JsonNode body = json(getAs(analyst, "/api/reviews?page=0&size=50")
                .andExpect(status().isOk()));

        assertEquals(count("SELECT count(*) FROM cases WHERE status = 'OPEN'"),
                body.get("totalElements").asLong());
        List<String> ids = caseIds(body);
        int newerIndex = ids.indexOf(newer.caseId().toString());
        int olderIndex = ids.indexOf(older.caseId().toString());
        assertTrue(newerIndex >= 0 && olderIndex >= 0);
        assertTrue(newerIndex < olderIndex, "Newest case must appear first");

        JsonNode newerNode = caseNode(body, newer.caseId());
        assertEquals(newer.transferId().toString(), newerNode.get("transferId").asText());
        assertEquals("OPEN", newerNode.get("caseStatus").asText());
        assertEquals(2_000_000L, newerNode.get("amountMinor").asLong());
        assertEquals("PENDING_REVIEW", newerNode.get("transferStatus").asText());
        assertEquals("ACTIVE", newerNode.get("holdStatus").asText());
        assertFalse(newerNode.has("email"), "Customer PII must not be exposed");
        assertFalse(newerNode.has("ownerUserId"), "Customer identity must not be exposed");
        assertFalse(newerNode.has("senderAccountId"), "Queue should not expose account identifiers");
        assertTrue(newerNode.get("createdAt").asText().length() > 0);
    }

    @Test
    void closedCasesAreExcludedFromOpenQueue() throws Exception {
        UUID analyst = reviewer("ANALYST", "ACTIVE");
        ReviewFixture open = reviewFixture();
        ReviewFixture approved = reviewFixture();
        ReviewFixture rejected = reviewFixture();
        closeCaseDirectly(approved.caseId(), "APPROVED", analyst, "Approved in setup");
        closeCaseDirectly(rejected.caseId(), "REJECTED", analyst, "Rejected in setup");

        JsonNode body = json(getAs(analyst, "/api/reviews?page=0&size=50")
                .andExpect(status().isOk()));
        List<String> ids = caseIds(body);

        assertTrue(ids.contains(open.caseId().toString()));
        assertFalse(ids.contains(approved.caseId().toString()));
        assertFalse(ids.contains(rejected.caseId().toString()));
        assertEquals(count("SELECT count(*) FROM cases WHERE status = 'OPEN'"),
                body.get("totalElements").asLong());
    }

    @Test
    void paginationReturnsDistinctPagesWithCorrectMetadata() throws Exception {
        UUID analyst = reviewer("ANALYST", "ACTIVE");
        ReviewFixture first = reviewFixture(1_000_000L, Instant.now().minusSeconds(30));
        ReviewFixture second = reviewFixture(2_000_000L, Instant.now().minusSeconds(20));
        ReviewFixture third = reviewFixture(3_000_000L, Instant.now().minusSeconds(10));

        JsonNode page0 = json(getAs(analyst, "/api/reviews?page=0&size=1")
                .andExpect(status().isOk()));
        JsonNode page1 = json(getAs(analyst, "/api/reviews?page=1&size=1")
                .andExpect(status().isOk()));

        assertEquals(0, page0.get("page").asInt());
        assertEquals(1, page0.get("size").asInt());
        assertEquals(1, page0.get("cases").size());
        assertTrue(page0.get("totalElements").asLong() >= 3);
        assertTrue(page0.get("totalPages").asInt() >= 3);
        assertNotEquals(page0.get("cases").get(0).get("caseId").asText(),
                page1.get("cases").get(0).get("caseId").asText());
        JsonNode allOpen = json(getAs(analyst, "/api/reviews?page=0&size=50")
                .andExpect(status().isOk()));
        List<String> allIds = caseIds(allOpen);
        assertTrue(allIds.contains(first.caseId().toString()));
        assertTrue(allIds.contains(second.caseId().toString()));
        assertTrue(allIds.contains(third.caseId().toString()));
    }

    @Test
    void customerCannotAccessReviewQueue() throws Exception {
        getAs(user("ACTIVE"), "/api/reviews").andExpect(status().isForbidden());
    }

    @Test
    void adminCanAccessQueueAndUnauthenticatedIsRejected() throws Exception {
        UUID admin = reviewer("ADMIN", "ACTIVE");
        getAs(admin, "/api/reviews").andExpect(status().isOk());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/reviews"))
                .andExpect(status().isUnauthorized());
    }

    private static List<String> caseIds(JsonNode body) {
        List<String> ids = new ArrayList<>();
        body.get("cases").forEach(node -> ids.add(node.get("caseId").asText()));
        return ids;
    }

    private static JsonNode caseNode(JsonNode body, UUID caseId) {
        for (JsonNode node : body.get("cases")) {
            if (caseId.toString().equals(node.get("caseId").asText())) {
                return node;
            }
        }
        fail("Case not found in queue: " + caseId);
        return null;
    }
}

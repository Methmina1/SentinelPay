package com.sentinelpay.backend.review;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** F: authorization, actor identity, CSRF and request validation on every review endpoint. */
class ReviewAuthorizationIntegrationTests extends ReviewIntegrationTestSupport {

    @Test
    void customerCannotAccessAnyReviewOperation() throws Exception {
        UUID customer = user("ACTIVE");
        ReviewFixture fixture = reviewFixture();
        Csrf csrf = csrf();

        getAs(customer, "/api/reviews").andExpect(status().isForbidden());
        getAs(customer, "/api/reviews/" + fixture.caseId()).andExpect(status().isForbidden());
        postAs(customer, csrf, "/api/reviews/" + fixture.caseId() + "/assign-to-me", "{}")
                .andExpect(status().isForbidden());
        postAs(customer, csrf, "/api/reviews/" + fixture.caseId() + "/approve",
                noteJson("Attempted approval")).andExpect(status().isForbidden());
        postAs(customer, csrf, "/api/reviews/" + fixture.caseId() + "/reject",
                noteJson("Attempted rejection")).andExpect(status().isForbidden());

        assertEquals("OPEN", jdbc.queryForObject(
                "SELECT status FROM cases WHERE id = ?", String.class, fixture.caseId()));
        assertEquals(0, caseAuditCount(fixture.caseId(), "CASE_APPROVED"));
        assertEquals(0, caseAuditCount(fixture.caseId(), "CASE_REJECTED"));
    }

    @Test
    void unauthenticatedRequestsAreRejectedAndUnsafeMethodsRequireCsrf() throws Exception {
        ReviewFixture fixture = reviewFixture();
        UUID analyst = fixture.analystId();

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/reviews/" + fixture.caseId()))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/reviews/" + fixture.caseId() + "/approve")
                        .header("Authorization", bearer(analyst))
                        .contentType("application/json")
                        .content(noteJson("Missing csrf")))
                .andExpect(status().isForbidden());
        assertEquals("OPEN", jdbc.queryForObject(
                "SELECT status FROM cases WHERE id = ?", String.class, fixture.caseId()));
    }

    @Test
    void clientSuppliedAnalystIdIsIgnoredAndActorComesFromPrincipal() throws Exception {
        ReviewFixture fixture = reviewFixture();
        UUID spoofedAnalyst = reviewer("ANALYST", "ACTIVE");
        String body = "{\"resolutionNote\":\"Reviewed\",\"analystUserId\":\""
                + spoofedAnalyst + "\",\"actorUserId\":\"" + spoofedAnalyst
                + "\",\"assignedUserId\":\"" + spoofedAnalyst + "\"}";

        JsonNode response = json(postAs(fixture.analystId(), csrf(),
                "/api/reviews/" + fixture.caseId() + "/approve", body)
                .andExpect(status().isOk()));

        assertEquals(fixture.analystId().toString(), response.get("assignedUserId").asText());
        assertEquals(fixture.analystId().toString(), jdbc.queryForObject(
                "SELECT assigned_user_id FROM cases WHERE id = ?", String.class, fixture.caseId()));
        assertEquals(fixture.analystId().toString(), jdbc.queryForObject("""
                SELECT actor_user_id FROM audit_events
                WHERE case_id = ? AND event_type = 'CASE_APPROVED'
                """, String.class, fixture.caseId()));
    }

    @Test
    void missingOrBlankResolutionNoteReturns400ForBothDecisions() throws Exception {
        ReviewFixture approveFixture = reviewFixture();
        ReviewFixture rejectFixture = reviewFixture();
        Csrf csrf = csrf();

        postAs(approveFixture.analystId(), csrf,
                "/api/reviews/" + approveFixture.caseId() + "/approve", "{}")
                .andExpect(status().isBadRequest());
        postAs(approveFixture.analystId(), csrf,
                "/api/reviews/" + approveFixture.caseId() + "/approve",
                "{\"resolutionNote\":\"   \"}")
                .andExpect(status().isBadRequest());
        postAs(rejectFixture.analystId(), csrf,
                "/api/reviews/" + rejectFixture.caseId() + "/reject", "{}")
                .andExpect(status().isBadRequest());
        postAs(rejectFixture.analystId(), csrf,
                "/api/reviews/" + rejectFixture.caseId() + "/reject",
                "{\"resolutionNote\":\"\"}")
                .andExpect(status().isBadRequest());

        assertEquals("OPEN", jdbc.queryForObject(
                "SELECT status FROM cases WHERE id = ?", String.class, approveFixture.caseId()));
        assertEquals("OPEN", jdbc.queryForObject(
                "SELECT status FROM cases WHERE id = ?", String.class, rejectFixture.caseId()));
        assertEquals(0, count("SELECT count(*) FROM ledger_transactions WHERE transfer_id = ?",
                approveFixture.transferId()));
    }
}

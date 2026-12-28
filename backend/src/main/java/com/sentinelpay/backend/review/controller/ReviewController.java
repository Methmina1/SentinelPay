package com.sentinelpay.backend.review.controller;

import com.sentinelpay.backend.review.dto.ReviewCaseResponse;
import com.sentinelpay.backend.review.dto.ReviewDecisionRequest;
import com.sentinelpay.backend.review.dto.ReviewDetailsResponse;
import com.sentinelpay.backend.review.dto.ReviewQueueResponse;
import com.sentinelpay.backend.review.service.ReviewService;
import com.sentinelpay.backend.security.AuthenticatedUserPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

/** Internal analyst review endpoints. Never exposed to CUSTOMER role. */
@Validated
@RestController
@RequestMapping("api/reviews")
public class ReviewController {

    private final ReviewService reviewService;

    public ReviewController(ReviewService reviewService) {
        this.reviewService = reviewService;
    }

    @GetMapping
    public ReviewQueueResponse getOpenQueue(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Positive int size
    ) {
        return reviewService.getOpenQueue(page, size);
    }

    @GetMapping("/{caseId}")
    public ReviewDetailsResponse getCaseDetails(@PathVariable UUID caseId) {
        return reviewService.getDetails(caseId);
    }

    @PostMapping("/{caseId}/assign-to-me")
    public ReviewCaseResponse assignToMe(
            Authentication authentication,
            @PathVariable UUID caseId,
            HttpServletRequest request
    ) {
        return reviewService.assignToMe(caseId, currentUserId(authentication), correlationId(request));
    }

    @PostMapping("/{caseId}/approve")
    public ReviewCaseResponse approve(
            Authentication authentication,
            @PathVariable UUID caseId,
            @Valid @RequestBody ReviewDecisionRequest body,
            HttpServletRequest request
    ) {
        return reviewService.approve(caseId, currentUserId(authentication), body, correlationId(request));
    }

    @PostMapping("/{caseId}/reject")
    public ReviewCaseResponse reject(
            Authentication authentication,
            @PathVariable UUID caseId,
            @Valid @RequestBody ReviewDecisionRequest body,
            HttpServletRequest request
    ) {
        return reviewService.reject(caseId, currentUserId(authentication), body, correlationId(request));
    }

    private static UUID currentUserId(Authentication authentication) {
        if (authentication == null
                || !(authentication.getPrincipal() instanceof AuthenticatedUserPrincipal principal)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return principal.getUserId();
    }

    private static UUID correlationId(HttpServletRequest request) {
        String header = request.getHeader("X-Correlation-Id");
        if (header != null && !header.isBlank()) {
            try {
                return UUID.fromString(header.trim());
            } catch (IllegalArgumentException ignored) {
                // Fall back to a generated correlation identifier.
            }
        }
        return UUID.randomUUID();
    }
}

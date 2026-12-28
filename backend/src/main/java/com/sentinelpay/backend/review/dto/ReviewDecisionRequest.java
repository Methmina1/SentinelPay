package com.sentinelpay.backend.review.dto;

import jakarta.validation.constraints.NotBlank;

/** Analyst decision payload. Actor identity always comes from the authenticated principal. */
public record ReviewDecisionRequest(
        @NotBlank(message = "resolutionNote is required")
        String resolutionNote
) {
}

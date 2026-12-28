package com.sentinelpay.backend.review.dto;

import java.util.List;

/** Paginated OPEN review queue. */
public record ReviewQueueResponse(
        int page,
        int size,
        long totalElements,
        int totalPages,
        List<ReviewCaseResponse> cases
) {
}

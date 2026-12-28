package com.sentinelpay.backend.review.service;

import com.sentinelpay.backend.audit.AuditEventService;
import com.sentinelpay.backend.ledger.services.LedgerService;
import com.sentinelpay.backend.risk.entity.AccountHold;
import com.sentinelpay.backend.risk.entity.ReviewCase;
import com.sentinelpay.backend.risk.enums.AccountHoldStatus;
import com.sentinelpay.backend.risk.enums.ReviewCaseStatus;
import com.sentinelpay.backend.risk.repository.AccountHoldRepository;
import com.sentinelpay.backend.risk.repository.ReviewCaseRepository;
import com.sentinelpay.backend.review.dto.ReviewCaseResponse;
import com.sentinelpay.backend.review.dto.ReviewDecisionRequest;
import com.sentinelpay.backend.review.dto.ReviewDetailsResponse;
import com.sentinelpay.backend.review.dto.ReviewQueueResponse;
import com.sentinelpay.backend.review.exception.ReviewException;
import com.sentinelpay.backend.review.repository.ReviewRepository;
import com.sentinelpay.backend.transfer.entity.Transfer;
import com.sentinelpay.backend.transfer.enums.TransferStatus;
import com.sentinelpay.backend.transfer.repository.TransferRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * Analyst review of transfers flagged by the Risk Engine with decision HOLD.
 * All workflows lock cases -> transfers -> holds in that fixed order, and
 * commit ledger, transfer, hold, case and audit changes in one transaction.
 */
@Service
@PreAuthorize("hasAnyRole('ANALYST', 'ADMIN')")
public class ReviewService {

    private static final int MAX_PAGE_SIZE = 50;
    private static final Sort QUEUE_SORT = Sort.by(
            Sort.Order.desc("createdAt"),
            Sort.Order.desc("id")
    );

    private final ReviewCaseRepository reviewCaseRepository;
    private final TransferRepository transferRepository;
    private final AccountHoldRepository accountHoldRepository;
    private final LedgerService ledgerService;
    private final AuditEventService auditEventService;
    private final ReviewRepository reviewRepository;

    public ReviewService(
            ReviewCaseRepository reviewCaseRepository,
            TransferRepository transferRepository,
            AccountHoldRepository accountHoldRepository,
            LedgerService ledgerService,
            AuditEventService auditEventService,
            ReviewRepository reviewRepository
    ) {
        this.reviewCaseRepository = reviewCaseRepository;
        this.transferRepository = transferRepository;
        this.accountHoldRepository = accountHoldRepository;
        this.ledgerService = ledgerService;
        this.auditEventService = auditEventService;
        this.reviewRepository = reviewRepository;
    }

    @Transactional(readOnly = true)
    public ReviewQueueResponse getOpenQueue(int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = size < 1 ? 20 : Math.min(size, MAX_PAGE_SIZE);
        return reviewRepository.findOpenQueue(PageRequest.of(safePage, safeSize, QUEUE_SORT));
    }

    @Transactional(readOnly = true)
    public ReviewDetailsResponse getDetails(UUID caseId) {
        requireCaseId(caseId);
        return reviewRepository.findDetails(caseId)
                .orElseThrow(() -> ReviewException.notFound("Review case not found"));
    }

    @Transactional
    public ReviewCaseResponse assignToMe(UUID caseId, UUID analystUserId, UUID correlationId) {
        requireCaseId(caseId);
        requireActor(analystUserId);

        ReviewCase reviewCase = lockCase(caseId);
        requireOpen(reviewCase);

        UUID previousAssignee = reviewCase.getAssignedUserId();
        if (!analystUserId.equals(previousAssignee)) {
            reviewCase.assignTo(analystUserId);
            reviewCaseRepository.saveAndFlush(reviewCase);
            auditEventService.recordCaseEvent(
                    analystUserId,
                    caseId,
                    "CASE_ASSIGNED",
                    correlationId(correlationId),
                    "transferId=" + reviewCase.getTransferId()
                            + ";assignedUserId=" + analystUserId
                            + ";previousAssignedUserId=" + (previousAssignee == null ? "none" : previousAssignee)
            );
        }
        return reviewRepository.toCaseResponse(reviewCase);
    }

    @Transactional
    public ReviewCaseResponse approve(
            UUID caseId,
            UUID analystUserId,
            ReviewDecisionRequest request,
            UUID correlationId
    ) {
        requireCaseId(caseId);
        requireActor(analystUserId);
        String note = requireResolutionNote(request);

        LockedReview locked = lockForDecision(caseId);
        ReviewCase reviewCase = locked.reviewCase();
        Transfer transfer = locked.transfer();
        AccountHold hold = locked.hold();

        Instant now = Instant.now();
        UUID ledgerTransactionId = ledgerService.postOriginalTransfer(
                transfer.getId(),
                transfer.getSenderAccountId(),
                transfer.getRecipientAccountId(),
                transfer.getAmountMinor()
        );
        transfer.markApproved(now);
        hold.capture(now);
        reviewCase.approve(analystUserId, note, now);

        transferRepository.saveAndFlush(transfer);
        accountHoldRepository.saveAndFlush(hold);
        reviewCaseRepository.saveAndFlush(reviewCase);

        auditEventService.recordCaseEvent(
                analystUserId,
                caseId,
                "CASE_APPROVED",
                correlationId(correlationId),
                "transferId=" + transfer.getId()
                        + ";decision=APPROVED"
                        + ";ledgerTransactionId=" + ledgerTransactionId
                        + ";resolutionNote=" + note
        );
        return reviewRepository.toCaseResponse(reviewCase);
    }

    @Transactional
    public ReviewCaseResponse reject(
            UUID caseId,
            UUID analystUserId,
            ReviewDecisionRequest request,
            UUID correlationId
    ) {
        requireCaseId(caseId);
        requireActor(analystUserId);
        String note = requireResolutionNote(request);

        LockedReview locked = lockForDecision(caseId);
        ReviewCase reviewCase = locked.reviewCase();
        Transfer transfer = locked.transfer();
        AccountHold hold = locked.hold();

        Instant now = Instant.now();
        transfer.markRejected();
        hold.release(now);
        reviewCase.reject(analystUserId, note, now);

        transferRepository.saveAndFlush(transfer);
        accountHoldRepository.saveAndFlush(hold);
        reviewCaseRepository.saveAndFlush(reviewCase);

        auditEventService.recordCaseEvent(
                analystUserId,
                caseId,
                "CASE_REJECTED",
                correlationId(correlationId),
                "transferId=" + transfer.getId()
                        + ";decision=REJECTED"
                        + ";resolutionNote=" + note
        );
        return reviewRepository.toCaseResponse(reviewCase);
    }

    /** Locks rows in the fixed order cases -> transfers -> holds. */
    private LockedReview lockForDecision(UUID caseId) {
        ReviewCase reviewCase = lockCase(caseId);
        requireOpen(reviewCase);

        Transfer transfer = transferRepository.findByIdForUpdate(reviewCase.getTransferId())
                .orElseThrow(() -> ReviewException.conflict("Associated transfer not found"));
        if (transfer.getStatus() != TransferStatus.PENDING_REVIEW) {
            throw ReviewException.conflict("Transfer is not pending review");
        }

        AccountHold hold = accountHoldRepository.findByTransferIdForUpdate(transfer.getId())
                .orElseThrow(() -> ReviewException.conflict("Associated account hold not found"));
        if (hold.getStatus() != AccountHoldStatus.ACTIVE) {
            throw ReviewException.conflict("Account hold is not active");
        }
        return new LockedReview(reviewCase, transfer, hold);
    }

    private ReviewCase lockCase(UUID caseId) {
        return reviewCaseRepository.findByIdForUpdate(caseId)
                .orElseThrow(() -> ReviewException.notFound("Review case not found"));
    }

    private static void requireOpen(ReviewCase reviewCase) {
        if (reviewCase.getStatus() != ReviewCaseStatus.OPEN) {
            throw ReviewException.conflict("Review case is already " + reviewCase.getStatus());
        }
    }

    private static String requireResolutionNote(ReviewDecisionRequest request) {
        if (request == null || request.resolutionNote() == null || request.resolutionNote().isBlank()) {
            throw ReviewException.badRequest("resolutionNote is required");
        }
        return request.resolutionNote().trim();
    }

    private static void requireCaseId(UUID caseId) {
        if (caseId == null) {
            throw ReviewException.badRequest("Case ID is required");
        }
    }

    private static void requireActor(UUID actorUserId) {
        if (actorUserId == null) {
            throw ReviewException.badRequest("Analyst identity is required");
        }
    }

    private static UUID correlationId(UUID provided) {
        return provided == null ? UUID.randomUUID() : provided;
    }

    private record LockedReview(ReviewCase reviewCase, Transfer transfer, AccountHold hold) {
    }
}

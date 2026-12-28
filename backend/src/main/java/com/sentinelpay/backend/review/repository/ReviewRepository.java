package com.sentinelpay.backend.review.repository;

import com.sentinelpay.backend.account.entity.Account;
import com.sentinelpay.backend.account.repository.AccountRepository;
import com.sentinelpay.backend.risk.entity.AccountHold;
import com.sentinelpay.backend.risk.entity.ReviewCase;
import com.sentinelpay.backend.risk.entity.RiskAssessment;
import com.sentinelpay.backend.risk.entity.RiskFactor;
import com.sentinelpay.backend.risk.enums.ReviewCaseStatus;
import com.sentinelpay.backend.risk.repository.AccountHoldRepository;
import com.sentinelpay.backend.risk.repository.ReviewCaseRepository;
import com.sentinelpay.backend.risk.repository.RiskAssessmentRepository;
import com.sentinelpay.backend.risk.repository.RiskFactorRepository;
import com.sentinelpay.backend.review.dto.ReviewCaseResponse;
import com.sentinelpay.backend.review.dto.ReviewDetailsResponse;
import com.sentinelpay.backend.review.dto.ReviewQueueResponse;
import com.sentinelpay.backend.transfer.entity.Transfer;
import com.sentinelpay.backend.transfer.repository.TransferRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Read-side projection for analyst review endpoints. Reuses existing entities and repositories. */
@Repository
public class ReviewRepository {

    private final ReviewCaseRepository reviewCaseRepository;
    private final TransferRepository transferRepository;
    private final AccountRepository accountRepository;
    private final AccountHoldRepository accountHoldRepository;
    private final RiskAssessmentRepository riskAssessmentRepository;
    private final RiskFactorRepository riskFactorRepository;

    public ReviewRepository(
            ReviewCaseRepository reviewCaseRepository,
            TransferRepository transferRepository,
            AccountRepository accountRepository,
            AccountHoldRepository accountHoldRepository,
            RiskAssessmentRepository riskAssessmentRepository,
            RiskFactorRepository riskFactorRepository
    ) {
        this.reviewCaseRepository = reviewCaseRepository;
        this.transferRepository = transferRepository;
        this.accountRepository = accountRepository;
        this.accountHoldRepository = accountHoldRepository;
        this.riskAssessmentRepository = riskAssessmentRepository;
        this.riskFactorRepository = riskFactorRepository;
    }

    @Transactional(readOnly = true, propagation = Propagation.MANDATORY)
    public ReviewQueueResponse findOpenQueue(Pageable pageable) {
        Page<ReviewCase> cases = reviewCaseRepository.findByStatus(ReviewCaseStatus.OPEN, pageable);
        List<UUID> transferIds = cases.getContent().stream()
                .map(ReviewCase::getTransferId)
                .toList();

        Map<UUID, Transfer> transfers = transferRepository.findAllById(transferIds).stream()
                .collect(Collectors.toMap(Transfer::getId, Function.identity()));
        Map<UUID, Account> accounts = accountRepository.findAllById(
                transfers.values().stream().map(Transfer::getSenderAccountId).toList()
        ).stream().collect(Collectors.toMap(Account::getId, Function.identity()));
        Map<UUID, AccountHold> holds = accountHoldRepository.findAllByTransferIdIn(transferIds).stream()
                .collect(Collectors.toMap(AccountHold::getTransferId, Function.identity()));

        List<ReviewCaseResponse> items = cases.getContent().stream()
                .map(reviewCase -> {
                    Transfer transfer = transfers.get(reviewCase.getTransferId());
                    Account sender = transfer == null
                            ? null : accounts.get(transfer.getSenderAccountId());
                    return ReviewCaseResponse.from(
                            reviewCase,
                            transfer,
                            sender == null ? null : sender.getCurrencyCode(),
                            holds.get(reviewCase.getTransferId())
                    );
                })
                .toList();

        return new ReviewQueueResponse(
                cases.getNumber(),
                cases.getSize(),
                cases.getTotalElements(),
                cases.getTotalPages(),
                items
        );
    }

    @Transactional(readOnly = true, propagation = Propagation.MANDATORY)
    public Optional<ReviewDetailsResponse> findDetails(UUID caseId) {
        return reviewCaseRepository.findById(caseId)
                .map(reviewCase -> {
                    Transfer transfer = transferRepository.findById(reviewCase.getTransferId()).orElse(null);
                    String currencyCode = transfer == null ? null : accountRepository
                            .findById(transfer.getSenderAccountId())
                            .map(Account::getCurrencyCode)
                            .orElse(null);
                    AccountHold hold = accountHoldRepository.findByTransferId(reviewCase.getTransferId())
                            .orElse(null);
                    RiskAssessment assessment = riskAssessmentRepository
                            .findByTransferIdOrderByAssessedAtDesc(reviewCase.getTransferId())
                            .stream().findFirst().orElse(null);
                    List<RiskFactor> factors = assessment == null
                            ? List.of()
                            : riskFactorRepository.findByRiskAssessmentIdOrderByFactorRankAsc(assessment.getId());
                    return ReviewDetailsResponse.from(
                            reviewCase, transfer, currencyCode, hold, assessment, factors
                    );
                });
    }

    @Transactional(readOnly = true, propagation = Propagation.MANDATORY)
    public ReviewCaseResponse toCaseResponse(ReviewCase reviewCase) {
        Transfer transfer = transferRepository.findById(reviewCase.getTransferId()).orElseThrow();
        String currencyCode = accountRepository.findById(transfer.getSenderAccountId())
                .map(Account::getCurrencyCode)
                .orElse(null);
        AccountHold hold = accountHoldRepository.findByTransferId(reviewCase.getTransferId()).orElse(null);
        return ReviewCaseResponse.from(reviewCase, transfer, currencyCode, hold);
    }
}

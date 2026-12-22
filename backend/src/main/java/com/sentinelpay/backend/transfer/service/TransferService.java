package com.sentinelpay.backend.transfer.service;

import com.sentinelpay.backend.account.entity.Account;
import com.sentinelpay.backend.account.repository.AccountBalanceRepository;
import com.sentinelpay.backend.account.repository.AccountRepository;
import com.sentinelpay.backend.ledger.services.LedgerService;
import com.sentinelpay.backend.risk.entity.AccountHold;
import com.sentinelpay.backend.risk.entity.ReviewCase;
import com.sentinelpay.backend.risk.model.RiskEvaluationResult;
import com.sentinelpay.backend.risk.repository.AccountHoldRepository;
import com.sentinelpay.backend.risk.repository.ReviewCaseRepository;
import com.sentinelpay.backend.risk.service.RiskAssessmentService;
import com.sentinelpay.backend.transfer.dto.TransferRequest;
import com.sentinelpay.backend.transfer.dto.TransferResponse;
import com.sentinelpay.backend.transfer.entity.Transfer;
import com.sentinelpay.backend.transfer.repository.IdempotencyKeyRepository;
import com.sentinelpay.backend.transfer.repository.TransferRepository;
import com.sentinelpay.backend.user.entity.User;
import com.sentinelpay.backend.user.enums.UserRole;
import com.sentinelpay.backend.user.enums.UserStatus;
import com.sentinelpay.backend.user.service.UserService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class TransferService {

    private static final String OPERATION_CREATE_TRANSFER = "CREATE_TRANSFER";
    private static final int MAX_PAGE_SIZE = 50;
    private static final Sort HISTORY_SORT = Sort.by(
            Sort.Order.desc("createdAt"),
            Sort.Order.desc("id")
    );

    private final TransferRepository transferRepository;
    private final AccountRepository accountRepository;
    private final AccountBalanceRepository accountBalanceRepository;
    private final LedgerService ledgerService;
    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final RiskAssessmentService riskAssessmentService;
    private final AccountHoldRepository accountHoldRepository;
    private final ReviewCaseRepository reviewCaseRepository;
    private final UserService userService;
    private final ObjectMapper objectMapper;

    public TransferService(
            TransferRepository transferRepository,
            AccountRepository accountRepository,
            AccountBalanceRepository accountBalanceRepository,
            LedgerService ledgerService,
            IdempotencyKeyRepository idempotencyKeyRepository,
            RiskAssessmentService riskAssessmentService,
            AccountHoldRepository accountHoldRepository,
            ReviewCaseRepository reviewCaseRepository,
            UserService userService,
            ObjectMapper objectMapper
    ) {
        this.transferRepository = transferRepository;
        this.accountRepository = accountRepository;
        this.accountBalanceRepository = accountBalanceRepository;
        this.ledgerService = ledgerService;
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.riskAssessmentService = riskAssessmentService;
        this.accountHoldRepository = accountHoldRepository;
        this.reviewCaseRepository = reviewCaseRepository;
        this.userService = userService;
        this.objectMapper = objectMapper;
    }

    public record TransferCommandResult(TransferResponse response, HttpStatus httpStatus) {
    }

    @Transactional
    public TransferCommandResult createWalletTransfer(
            UUID actorUserId,
            TransferRequest request,
            String idempotencyKey
    ) {
        validateActorUserId(actorUserId);
        validateRequest(request);
        validateIdempotencyKey(idempotencyKey);

        String requestHash = calculateRequestHash(OPERATION_CREATE_TRANSFER, request);

        int claimed = idempotencyKeyRepository.claim(
                actorUserId,
                OPERATION_CREATE_TRANSFER,
                idempotencyKey,
                requestHash
        );

        if (claimed == 0) {
            return handleExistingIdempotencyRecord(actorUserId, idempotencyKey, requestHash);
        }

        User actor = requireCustomerActor(actorUserId);

        Account sender = accountRepository.lockById(request.senderAccountId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Sender account not found"
                ));
        validateSenderOwnership(actorUserId, sender);
        validateAccountType(sender, "Sender");

        Account recipient = accountRepository.findById(request.recipientAccountId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Recipient account not found"
                ));
        validateAccountType(recipient, "Recipient");
        validateDistinctAccounts(sender, recipient);
        validateCurrencyMatch(sender, recipient);
        validateAccountOwners(actor, recipient);

        long availableBeforeDecision = availableBalanceMinor(sender);
        if (availableBeforeDecision < request.amountMinor()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Insufficient available balance"
            );
        }

        Transfer transfer = transferRepository.saveAndFlush(
                Transfer.createWalletTransfer(
                        sender.getId(),
                        recipient.getId(),
                        request.amountMinor()
                )
        );

        RiskEvaluationResult risk = riskAssessmentService.assess(
                transfer,
                sender.getCurrencyCode(),
                availableBeforeDecision,
                actorUserId,
                transfer.getId()
        );

        TransferCommandResult result = applyDecision(transfer, sender, request.amountMinor(), risk);

        idempotencyKeyRepository.markCompleted(
                actorUserId,
                OPERATION_CREATE_TRANSFER,
                idempotencyKey,
                transfer.getId(),
                result.httpStatus().value(),
                serialize(result.response())
        );

        return result;
    }

    @Transactional(readOnly = true)
    public TransferResponse getTransferForUser(UUID actorUserId, UUID transferId) {
        validateActorUserId(actorUserId);

        if (transferId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Transfer ID is required");
        }

        Transfer transfer = transferRepository.findVisibleForUserById(actorUserId, transferId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Transfer not found"
                ));

        return mapToResponse(transfer, currencyFor(transfer));
    }

    @Transactional(readOnly = true)
    public Page<TransferResponse> getMyTransfers(UUID actorUserId, Pageable pageable) {
        validateActorUserId(actorUserId);

        PageRequest safePageRequest = safePageRequest(pageable);
        Page<Transfer> transfers = transferRepository.findVisibleForUser(
                actorUserId,
                safePageRequest
        );

        Set<UUID> senderAccountIds = transfers.getContent().stream()
                .map(Transfer::getSenderAccountId)
                .collect(Collectors.toSet());

        Map<UUID, String> currenciesByAccountId = accountRepository.findAllById(senderAccountIds)
                .stream()
                .collect(Collectors.toMap(
                        Account::getId,
                        Account::getCurrencyCode,
                        (first, ignored) -> first
                ));

        return transfers.map(transfer -> {
            String currencyCode = currenciesByAccountId.get(transfer.getSenderAccountId());
            if (currencyCode == null) {
                throw new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Account not found for transfer"
                );
            }
            return mapToResponse(transfer, currencyCode);
        });
    }

    private void validateActorUserId(UUID actorUserId) {
        if (actorUserId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Actor user ID is required");
        }
    }

    private void validateRequest(TransferRequest request) {
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Transfer request is required");
        }
        if (request.senderAccountId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "senderAccountId is required");
        }
        if (request.recipientAccountId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "recipientAccountId is required");
        }
        if (request.amountMinor() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "amountMinor must be positive");
        }
        if (request.senderAccountId().equals(request.recipientAccountId())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Sender and recipient accounts must be different"
            );
        }
    }

    private void validateIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Idempotency-Key header is required"
            );
        }
        if (idempotencyKey.length() > 180) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Idempotency-Key is too long"
            );
        }
    }

    private String calculateRequestHash(String operation, TransferRequest request) {
        String canonical = String.join(
                "|",
                operation,
                request.senderAccountId().toString(),
                request.recipientAccountId().toString(),
                Long.toString(request.amountMinor())
        );

        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    private TransferCommandResult handleExistingIdempotencyRecord(
            UUID actorUserId,
            String idempotencyKey,
            String requestHash
    ) {
        IdempotencyKeyRepository.IdempotencyRecord existing = idempotencyKeyRepository.find(
                        actorUserId,
                        OPERATION_CREATE_TRANSFER,
                        idempotencyKey
                )
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Idempotency key could not be resolved"
                ));

        if (!requestHash.equals(existing.requestHash())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Idempotency key was used with a different request"
            );
        }

        if (!"COMPLETED".equals(existing.state()) || existing.transferId() == null) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Idempotency key is still being processed"
            );
        }

        Transfer original = transferRepository.findById(existing.transferId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Idempotency key references a missing transfer"
                ));

        TransferResponse response = deserializeOrMap(existing, original);
        HttpStatus status = existing.httpStatus() == null
                ? HttpStatus.CREATED
                : HttpStatus.valueOf(existing.httpStatus());
        return new TransferCommandResult(response, status);
    }

    private User requireCustomerActor(UUID actorUserId) {
        User actor = userService.getUserById(actorUserId);

        if (actor.getRole() != UserRole.CUSTOMER) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Only customers can create wallet transfers"
            );
        }
        if (actor.getStatus() != UserStatus.ACTIVE) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Account owner is not active"
            );
        }
        return actor;
    }

    private void validateSenderOwnership(UUID actorUserId, Account sender) {
        if (!actorUserId.equals(sender.getOwnerUserId())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Sender account does not belong to the authenticated user"
            );
        }
    }

    private void validateAccountType(Account account, String label) {
        if (account.getAccountType() != Account.AccountType.CUSTOMER) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    label + " account must be a CUSTOMER account"
            );
        }
    }

    private void validateDistinctAccounts(Account sender, Account recipient) {
        if (sender.getId().equals(recipient.getId())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Sender and recipient accounts must be different"
            );
        }
    }

    private void validateCurrencyMatch(Account sender, Account recipient) {
        if (!sender.getCurrencyCode().equals(recipient.getCurrencyCode())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Sender and recipient accounts must use the same currency"
            );
        }
    }

    private void validateAccountOwners(User actor, Account recipient) {
        if (recipient.getOwnerUserId() == null) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Recipient account owner is required"
            );
        }

        User recipientOwner = userService.getUserById(recipient.getOwnerUserId());
        if (recipientOwner.getStatus() != UserStatus.ACTIVE) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Recipient account owner is not active"
            );
        }

        if (actor.getStatus() != UserStatus.ACTIVE) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Sender account owner is not active"
            );
        }
    }

    private long availableBalanceMinor(Account sender) {
        AccountBalanceRepository.BalanceRow balance = accountBalanceRepository
                .findBalanceByAccountId(sender.getId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Sender balance not found"
                ));
        if (balance.getAvailableMinor() == null) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Sender available balance is unavailable"
            );
        }
        return balance.getAvailableMinor();
    }

    private TransferCommandResult applyDecision(
            Transfer transfer,
            Account sender,
            long amountMinor,
            RiskEvaluationResult risk
    ) {
        HttpStatus status;
        switch (risk.decision()) {
            case ALLOW -> {
                ledgerService.postOriginalTransfer(
                        transfer.getId(),
                        transfer.getSenderAccountId(),
                        transfer.getRecipientAccountId(),
                        amountMinor
                );
                transfer.markCompleted(Instant.now());
                status = HttpStatus.CREATED;
            }
            case STEP_UP -> {
                transfer.markPendingVerification();
                accountHoldRepository.save(AccountHold.active(transfer.getId(), Instant.now()));
                status = HttpStatus.ACCEPTED;
            }
            case HOLD -> {
                transfer.markPendingReview();
                accountHoldRepository.save(AccountHold.active(transfer.getId(), Instant.now()));
                reviewCaseRepository.save(ReviewCase.open(transfer.getId(), Instant.now()));
                status = HttpStatus.ACCEPTED;
            }
            case BLOCK -> {
                transfer.markBlocked();
                status = HttpStatus.UNPROCESSABLE_CONTENT;
            }
            default -> throw new IllegalStateException("Unsupported risk decision: " + risk.decision());
        }

        transfer = transferRepository.saveAndFlush(transfer);
        return new TransferCommandResult(mapToResponse(transfer, sender.getCurrencyCode()), status);
    }

    private PageRequest safePageRequest(Pageable pageable) {
        int page = pageable == null ? 0 : Math.max(0, pageable.getPageNumber());
        int size = pageable == null ? 20 : pageable.getPageSize();
        if (size < 1) {
            size = 20;
        }
        size = Math.min(size, MAX_PAGE_SIZE);
        return PageRequest.of(page, size, HISTORY_SORT);
    }

    private String currencyFor(Transfer transfer) {
        return accountRepository.findById(transfer.getSenderAccountId())
                .map(Account::getCurrencyCode)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Account not found for transfer"
                ));
    }

    private TransferResponse mapToResponse(Transfer transfer, String currencyCode) {
        return TransferResponse.from(transfer, currencyCode);
    }

    private TransferResponse deserializeOrMap(IdempotencyKeyRepository.IdempotencyRecord record, Transfer transfer) {
        if (record.responseBody() != null && !record.responseBody().isBlank()) {
            try {
                return objectMapper.readValue(record.responseBody(), TransferResponse.class);
            } catch (JacksonException ignored) {
                // Fall back to the durable transfer row if an older/stale payload is unreadable.
            }
        }
        return mapToResponse(transfer, currencyFor(transfer));
    }

    private String serialize(TransferResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Could not serialize transfer response", ex);
        }
    }
}

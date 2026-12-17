package com.sentinelpay.backend.transfer.service;

import com.sentinelpay.backend.account.entity.Account;
import com.sentinelpay.backend.account.repository.AccountBalanceRepository;
import com.sentinelpay.backend.account.repository.AccountRepository;
import com.sentinelpay.backend.ledger.services.LedgerService;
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
    private final UserService userService;
    private final ObjectMapper objectMapper;

    public TransferService(
            TransferRepository transferRepository,
            AccountRepository accountRepository,
            AccountBalanceRepository accountBalanceRepository,
            LedgerService ledgerService,
            IdempotencyKeyRepository idempotencyKeyRepository,
            UserService userService,
            ObjectMapper objectMapper
    ) {
        this.transferRepository = transferRepository;
        this.accountRepository = accountRepository;
        this.accountBalanceRepository = accountBalanceRepository;
        this.ledgerService = ledgerService;
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.userService = userService;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public TransferResponse createWalletTransfer(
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

        validateSufficientBalance(sender, request.amountMinor());

        Transfer transfer = transferRepository.saveAndFlush(
                Transfer.createWalletTransfer(
                        sender.getId(),
                        recipient.getId(),
                        request.amountMinor()
                )
        );

        ledgerService.postOriginalTransfer(
                transfer.getId(),
                sender.getId(),
                recipient.getId(),
                request.amountMinor()
        );

        transfer.markCompleted(Instant.now());
        transfer = transferRepository.saveAndFlush(transfer);

        TransferResponse response = mapToResponse(transfer, sender.getCurrencyCode());

        idempotencyKeyRepository.markCompleted(
                actorUserId,
                OPERATION_CREATE_TRANSFER,
                idempotencyKey,
                transfer.getId(),
                HttpStatus.CREATED.value(),
                serialize(response)
        );

        return response;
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

    private TransferResponse handleExistingIdempotencyRecord(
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

        return mapToResponse(original, currencyFor(original));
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

    private void validateSufficientBalance(Account sender, long amountMinor) {
        AccountBalanceRepository.BalanceRow balance = accountBalanceRepository
                .findBalanceByAccountId(sender.getId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Sender balance not found"
                ));

        Long availableMinor = balance.getAvailableMinor();
        if (availableMinor == null || availableMinor < amountMinor) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Insufficient available balance"
            );
        }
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

    private String serialize(TransferResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Could not serialize transfer response", ex);
        }
    }
}

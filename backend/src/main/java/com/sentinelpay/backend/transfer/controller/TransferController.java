package com.sentinelpay.backend.transfer.controller;

import com.sentinelpay.backend.security.AuthenticatedUserPrincipal;
import com.sentinelpay.backend.transfer.dto.TransferRequest;
import com.sentinelpay.backend.transfer.dto.TransferResponse;
import com.sentinelpay.backend.transfer.service.TransferService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Validated
@RestController
@RequestMapping("api/transfers")
public class TransferController {

    private final TransferService transferService;

    public TransferController(TransferService transferService) {
        this.transferService = transferService;
    }

    @PostMapping
    public ResponseEntity<TransferResponse> createTransfer(
            Authentication authentication,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody TransferRequest request
    ) {
        TransferService.TransferCommandResult result = transferService.createWalletTransfer(
                currentUserId(authentication),
                request,
                idempotencyKey
        );
        return ResponseEntity.status(result.httpStatus()).body(result.response());
    }

    @GetMapping("/{transferId}")
    public TransferResponse getTransfer(
            Authentication authentication,
            @PathVariable UUID transferId
    ) {
        return transferService.getTransferForUser(currentUserId(authentication), transferId);
    }

    @GetMapping
    public Page<TransferResponse> getMyTransfers(
            Authentication authentication,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Positive int size
    ) {
        return transferService.getMyTransfers(
                currentUserId(authentication),
                PageRequest.of(page, size)
        );
    }

    private UUID currentUserId(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUserPrincipal principal)) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required"
            );
        }
        return principal.getUserId();
    }
}

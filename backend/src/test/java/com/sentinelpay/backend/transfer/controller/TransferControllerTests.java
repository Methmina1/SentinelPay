package com.sentinelpay.backend.transfer.controller;

import com.sentinelpay.backend.security.AuthenticatedUserPrincipal;
import com.sentinelpay.backend.transfer.dto.TransferRequest;
import com.sentinelpay.backend.transfer.dto.TransferResponse;
import com.sentinelpay.backend.transfer.enums.TransferKind;
import com.sentinelpay.backend.transfer.enums.TransferStatus;
import com.sentinelpay.backend.transfer.service.TransferService;
import com.sentinelpay.backend.user.enums.UserRole;
import com.sentinelpay.backend.user.enums.UserStatus;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TransferControllerTests {

    private final TransferService transferService = mock(TransferService.class);
    private final MockMvc mockMvc = MockMvcBuilders
            .standaloneSetup(new TransferController(transferService))
            .build();
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final UUID actor = UUID.randomUUID();
    private final UsernamePasswordAuthenticationToken principal = auth(actor);

    @Test
    void createTransferUsesAuthenticatedPrincipalAndRequiresIdempotencyKey() throws Exception {
        UUID sender = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        TransferResponse response = response(UUID.randomUUID(), sender, recipient);
        when(transferService.createWalletTransfer(
                eq(actor), any(TransferRequest.class), eq("key-1")))
                .thenReturn(new TransferService.TransferCommandResult(response, HttpStatus.CREATED));

        String body = objectMapper.writeValueAsString(
                new TransferRequest(sender, recipient, 400));

        mockMvc.perform(post("/api/transfers")
                        .principal(principal)
                        .header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(response.id().toString()))
                .andExpect(jsonPath("$.amountMinor").value(400));

        verify(transferService).createWalletTransfer(
                eq(actor), any(TransferRequest.class), eq("key-1"));
    }

    @Test
    void blockedTransferReturnsSafe422Body() throws Exception {
        UUID sender = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        TransferResponse response = new TransferResponse(
                UUID.randomUUID(), sender, recipient, 400, "USD",
                TransferKind.WALLET_TRANSFER, TransferStatus.BLOCKED, Instant.now(), null);
        when(transferService.createWalletTransfer(eq(actor), any(TransferRequest.class), eq("block-key")))
                .thenReturn(new TransferService.TransferCommandResult(response, HttpStatus.UNPROCESSABLE_CONTENT));

        mockMvc.perform(post("/api/transfers")
                        .principal(principal)
                        .header("Idempotency-Key", "block-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new TransferRequest(sender, recipient, 400))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.status").value("BLOCKED"))
                .andExpect(jsonPath("$.score").doesNotExist())
                .andExpect(jsonPath("$.factors").doesNotExist());
    }

    @Test
    void createTransferRejectsMissingIdempotencyKeyBeforeCallingService() throws Exception {
        String body = objectMapper.writeValueAsString(
                new TransferRequest(UUID.randomUUID(), UUID.randomUUID(), 400));

        mockMvc.perform(post("/api/transfers")
                        .principal(principal)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
    }

    @Test
    void getTransferUsesAuthenticatedPrincipal() throws Exception {
        UUID transferId = UUID.randomUUID();
        TransferResponse response = response(
                transferId, UUID.randomUUID(), UUID.randomUUID());
        when(transferService.getTransferForUser(actor, transferId)).thenReturn(response);

        mockMvc.perform(get("/api/transfers/{transferId}", transferId)
                        .principal(principal))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(transferId.toString()));

        verify(transferService).getTransferForUser(actor, transferId);
    }

    @Test
    void historyUsesAuthenticatedPrincipalAndRequestedPaging() throws Exception {
        when(transferService.getMyTransfers(eq(actor), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(1, 10), 0));

        mockMvc.perform(get("/api/transfers")
                        .principal(principal)
                        .param("page", "1")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray());

        verify(transferService).getMyTransfers(eq(actor), any(Pageable.class));
    }

    @Test
    void missingPrincipalIsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/transfers"))
                .andExpect(status().isUnauthorized());
    }

    private static UsernamePasswordAuthenticationToken auth(UUID userId) {
        AuthenticatedUserPrincipal p = new AuthenticatedUserPrincipal(userId, "user@example.com", UserRole.CUSTOMER, UserStatus.ACTIVE);
        return new UsernamePasswordAuthenticationToken(p, null, List.of());
    }

    private TransferResponse response(UUID id, UUID sender, UUID recipient) {
        Instant now = Instant.now();
        return new TransferResponse(
                id,
                sender,
                recipient,
                400,
                "USD",
                TransferKind.WALLET_TRANSFER,
                TransferStatus.COMPLETED,
                now,
                now
        );
    }
}

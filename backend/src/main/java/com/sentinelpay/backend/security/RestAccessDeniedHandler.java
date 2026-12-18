package com.sentinelpay.backend.security;

import com.sentinelpay.backend.audit.AuditEventService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.UUID;

@Component
public class RestAccessDeniedHandler implements AccessDeniedHandler {

    private final SecurityErrorWriter errorWriter;
    private final AuditEventService auditEventService;
    private final JwtService jwtService;

    public RestAccessDeniedHandler(SecurityErrorWriter errorWriter, AuditEventService auditEventService, JwtService jwtService) {
        this.errorWriter = errorWriter;
        this.auditEventService = auditEventService;
        this.jwtService = jwtService;
    }

    @Override
    public void handle(
            HttpServletRequest request,
            HttpServletResponse response,
            AccessDeniedException accessDeniedException
    ) throws IOException {
        recordDeniedAccess(request);
        errorWriter.write(request, response, HttpServletResponse.SC_FORBIDDEN, "Access denied");
    }

    private void recordDeniedAccess(HttpServletRequest request) {
        UUID actorUserId = null;
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith("Bearer ")) {
            String token = header.substring(7).trim();
            try {
                actorUserId = jwtService.extractUserId(token);
            } catch (RuntimeException ignored) {
                // Do not leak token parsing details; audit without actor if unavailable.
            }
        }
        UUID correlationId = correlationId(request);
        String details = "path=" + request.getRequestURI() + ";method=" + request.getMethod();
        try {
            auditEventService.recordAuthEvent(actorUserId, "AUTHZ_DENIED", correlationId, details);
        } catch (RuntimeException ignored) {
            // Do not block the security response on audit persistence failures.
        }
    }

    private static UUID correlationId(HttpServletRequest request) {
        String header = request.getHeader("X-Correlation-Id");
        if (header != null && !header.isBlank()) {
            try {
                return UUID.fromString(header.trim());
            } catch (IllegalArgumentException ignored) {
                // Fall back to a generated correlation ID.
            }
        }
        return UUID.randomUUID();
    }
}

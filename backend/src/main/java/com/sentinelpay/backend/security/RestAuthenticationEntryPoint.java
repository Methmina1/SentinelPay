package com.sentinelpay.backend.security;

import com.sentinelpay.backend.audit.AuditEventService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.UUID;

@Component
public class RestAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final SecurityErrorWriter errorWriter;
    private final AuditEventService auditEventService;

    public RestAuthenticationEntryPoint(SecurityErrorWriter errorWriter, AuditEventService auditEventService) {
        this.errorWriter = errorWriter;
        this.auditEventService = auditEventService;
    }

    @Override
    public void commence(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException authException
    ) throws IOException {
        recordDenied(request);
        errorWriter.write(request, response, HttpServletResponse.SC_UNAUTHORIZED, "Authentication required");
    }

    private void recordDenied(HttpServletRequest request) {
        try {
            String details = "path=" + request.getRequestURI() + ";method=" + request.getMethod();
            auditEventService.recordAuthEvent(null, "AUTHN_DENIED", correlationId(request), details);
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

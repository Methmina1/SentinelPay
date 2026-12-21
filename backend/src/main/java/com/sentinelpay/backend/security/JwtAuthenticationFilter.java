package com.sentinelpay.backend.security;

import com.sentinelpay.backend.audit.AuditEventService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final CustomUserDetailsService userDetailsService;
    private final SecurityErrorWriter errorWriter;
    private final AuditEventService auditEventService;
    private final SecurityAuditThrottle auditThrottle;

    public JwtAuthenticationFilter(
            JwtService jwtService,
            CustomUserDetailsService userDetailsService,
            SecurityErrorWriter errorWriter,
            AuditEventService auditEventService,
            SecurityAuditThrottle auditThrottle
    ) {
        this.jwtService = jwtService;
        this.userDetailsService = userDetailsService;
        this.errorWriter = errorWriter;
        this.auditEventService = auditEventService;
        this.auditThrottle = auditThrottle;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.startsWith("Bearer ")) {
            filterChain.doFilter(request, response);
            return;
        }

        if (SecurityContextHolder.getContext().getAuthentication() != null) {
            filterChain.doFilter(request, response);
            return;
        }

        String token = header.substring(7).trim();
        if (token.isEmpty()) {
            filterChain.doFilter(request, response);
            return;
        }

        try {
            UUID userId = jwtService.extractUserId(token);
            AuthenticatedUserPrincipal principal = userDetailsService.loadActivePrincipalById(userId);
            UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                    principal,
                    null,
                    List.of(new SimpleGrantedAuthority("ROLE_" + principal.getRole().name()))
            );
            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
            SecurityContextHolder.getContext().setAuthentication(authentication);
            filterChain.doFilter(request, response);
        } catch (RuntimeException ex) {
            // Invalid signature, expiry, subject or disabled/unknown user — all map to the same safe 401.
            rejectInvalidToken(request, response);
        }
    }

    private void rejectInvalidToken(HttpServletRequest request, HttpServletResponse response) throws IOException {
        SecurityContextHolder.clearContext();
        recordInvalidToken(request);
        errorWriter.write(request, response, HttpServletResponse.SC_UNAUTHORIZED, "Authentication required");
    }

    private void recordInvalidToken(HttpServletRequest request) {
        if (!auditThrottle.allow("invalid-jwt:" + request.getRemoteAddr())) {
            return;
        }
        UUID correlationId = null;
        String header = request.getHeader("X-Correlation-Id");
        if (header != null && !header.isBlank()) {
            try {
                correlationId = UUID.fromString(header.trim());
            } catch (IllegalArgumentException ignored) {
                // Fall back to a generated identifier.
            }
        }
        String details = "path=" + request.getRequestURI()
                + ";method=" + request.getMethod()
                + ";reason=invalid_token";
        try {
            auditEventService.recordAuthEvent(
                    null,
                    "AUTHN_DENIED",
                    correlationId == null ? UUID.randomUUID() : correlationId,
                    details
            );
        } catch (RuntimeException ignored) {
            // Do not block the security response on audit persistence failures.
        }
    }
}

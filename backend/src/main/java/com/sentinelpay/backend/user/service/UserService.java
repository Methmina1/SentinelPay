package com.sentinelpay.backend.user.service;

import com.sentinelpay.backend.audit.AuditEventService;
import com.sentinelpay.backend.security.AuthenticatedUserPrincipal;
import com.sentinelpay.backend.security.JwtService;
import com.sentinelpay.backend.security.LoginAttemptGuard;
import com.sentinelpay.backend.user.dto.AuthResponse;
import com.sentinelpay.backend.user.dto.LoginRequest;
import com.sentinelpay.backend.user.dto.RegisterRequest;
import com.sentinelpay.backend.user.dto.UserResponse;
import com.sentinelpay.backend.user.entity.User;
import com.sentinelpay.backend.user.enums.UserStatus;
import com.sentinelpay.backend.user.repository.UserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;

@Service
public class UserService {

    private static final int MAX_PASSWORD_BYTES = 72;
    private static final String INVALID_CREDENTIALS = "Invalid email or password";

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuditEventService auditEventService;
    private final LoginAttemptGuard loginAttemptGuard;

    public UserService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            AuditEventService auditEventService,
            LoginAttemptGuard loginAttemptGuard
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.auditEventService = auditEventService;
        this.loginAttemptGuard = loginAttemptGuard;
    }

    @Transactional(readOnly = true)
    public User getUserById(UUID id) {
        if (id == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "User ID is required");
        }
        return userRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
    }

    @Transactional(readOnly = true)
    public User getActiveUserById(UUID id) {
        User user = getUserById(id);
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return user;
    }

    @Transactional(readOnly = true)
    public UserResponse getCurrentUser(UUID userId) {
        return UserResponse.from(getActiveUserById(userId));
    }

    @Transactional(readOnly = true)
    public User getUserByEmail(String email) {
        String normalizedEmail = normalizeEmail(email);
        return userRepository.findByEmailIgnoreCase(normalizedEmail)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
    }

    @Transactional
    public UserResponse registerCustomer(RegisterRequest request) {
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Registration request is required");
        }
        String normalizedEmail = normalizeEmail(request.email());
        String rawPassword = validatePasswordForRegistration(request.password());

        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email already exists");
        }

        User user = User.registerCustomer(normalizedEmail, passwordEncoder.encode(rawPassword));
        try {
            return UserResponse.from(userRepository.saveAndFlush(user));
        } catch (DataIntegrityViolationException ex) {
            // Handles concurrent registrations that pass the existence check.
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email already exists", ex);
        }
    }

    /**
     * Compatibility method for existing internal/tests usage.
     */
    @Transactional
    public User createUser(String email, String rawPassword) {
        String normalizedEmail = normalizeEmail(email);
        String validatedPassword = validatePasswordForInternalUse(rawPassword);
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email already exists");
        }
        User user = User.registerCustomer(normalizedEmail, passwordEncoder.encode(validatedPassword));
        try {
            return userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email already exists", ex);
        }
    }

    @Transactional
    public AuthResponse authenticate(LoginRequest request) {
        return authenticate(request, null);
    }

    @Transactional
    public AuthResponse authenticate(LoginRequest request, String clientAddress) {
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Login request is required");
        }
        String normalizedEmail = normalizeEmail(request.email());
        String rawPassword = validatePasswordForLogin(request.password());
        UUID correlationId = UUID.randomUUID();
        String attemptKey = normalizedEmail + "|" + (clientAddress == null ? "unknown" : clientAddress);

        // The response stays generic so the endpoint cannot be used to enumerate accounts.
        if (loginAttemptGuard.isBlocked(attemptKey)) {
            auditEventService.recordAuthEvent(null, "AUTH_LOGIN_RATE_LIMITED", correlationId, "reason=too_many_attempts");
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, INVALID_CREDENTIALS);
        }

        User user = userRepository.findByEmailIgnoreCase(normalizedEmail).orElse(null);
        if (user == null || !passwordEncoder.matches(rawPassword, user.getPasswordHash()) || user.getStatus() != UserStatus.ACTIVE) {
            loginAttemptGuard.recordFailure(attemptKey);
            auditEventService.recordAuthEvent(user == null ? null : user.getId(), "AUTH_LOGIN_FAILED", correlationId, "reason=invalid_credentials");
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, INVALID_CREDENTIALS);
        }

        loginAttemptGuard.recordSuccess(attemptKey);
        String token = jwtService.generateAccessToken(user);
        auditEventService.recordAuthEvent(user.getId(), "AUTH_LOGIN_SUCCESS", correlationId, "result=success");
        return AuthResponse.bearer(token, jwtService.getExpirationSeconds(), UserResponse.from(user));
    }

    @Transactional
    @PreAuthorize("hasRole('ADMIN')")
    public void disableUser(UUID id) {
        User user = getUserById(id);
        if (user.getStatus() == UserStatus.DISABLED) {
            return;
        }
        user.disable();
        recordStatusChange(id, "USER_DISABLED");
    }

    @Transactional
    @PreAuthorize("hasRole('ADMIN')")
    public void enableUser(UUID id) {
        User user = getUserById(id);
        if (user.getStatus() == UserStatus.ACTIVE) {
            return;
        }
        user.enable();
        recordStatusChange(id, "USER_ENABLED");
    }

    /**
     * Records an administrative status change without persisting credentials, tokens or secrets.
     */
    private void recordStatusChange(UUID targetUserId, String eventType) {
        UUID actorUserId = null;
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUserPrincipal principal) {
            actorUserId = principal.getUserId();
        }
        auditEventService.recordAuthEvent(
                actorUserId,
                eventType,
                UUID.randomUUID(),
                "targetUserId=" + targetUserId
        );
    }

    // helper function
    public static String normalizeEmail(String email) {
        if (email == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Email cannot be null");
        }
        String trimmed = email.trim().toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Email cannot be empty");
        }
        return trimmed;
    }

    private static String validatePasswordForRegistration(String rawPassword) {
        String password = validatePasswordCommon(rawPassword);
        if (password.length() < 8) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password must be at least 8 characters");
        }
        if (!hasLetterAndDigit(password)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password must contain at least one letter and one number");
        }
        return password;
    }

    private static String validatePasswordForLogin(String rawPassword) {
        // Do not leak password policy details on login; only enforce basic sanity/BCrypt limit.
        return validatePasswordCommon(rawPassword);
    }

    private static String validatePasswordForInternalUse(String rawPassword) {
        // Preserves existing internal/test behavior while still enforcing non-empty and bcrypt byte limit.
        String password = validatePasswordCommon(rawPassword);
        return password;
    }

    private static String validatePasswordCommon(String rawPassword) {
        if (rawPassword == null || rawPassword.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password cannot be empty");
        }
        if (rawPassword.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password must be at most 72 bytes");
        }
        return rawPassword;
    }

    private static boolean hasLetterAndDigit(String value) {
        boolean hasLetter = false;
        boolean hasDigit = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            hasLetter = hasLetter || Character.isLetter(c);
            hasDigit = hasDigit || Character.isDigit(c);
            if (hasLetter && hasDigit) {
                return true;
            }
        }
        return false;
    }
}


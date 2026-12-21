package com.sentinelpay.backend.auth;

import com.sentinelpay.backend.PostgresIntegrationTestSupport;
import com.sentinelpay.backend.user.enums.UserRole;
import com.sentinelpay.backend.user.enums.UserStatus;
import com.sentinelpay.backend.user.repository.UserRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "app.http.max-body-bytes=1024")
@AutoConfigureMockMvc
class AuthSecurityIntegrationTests extends PostgresIntegrationTestSupport {

    @Autowired MockMvc mvc;
    @Autowired UserRepository userRepository;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired JdbcTemplate jdbc;

    @Value("${app.jwt.secret}")
    String jwtSecret;

    private record Csrf(String token, Cookie cookie) {}

    @Test
    void registerCreatesCustomerAndNeverReturnsPassword() throws Exception {
        String email = uniqueEmail();
        Csrf csrf = csrf();
        mvc.perform(post("/api/auth/register")
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email.toUpperCase() + "\",\"password\":\"Password123!\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        var user = userRepository.findByEmailIgnoreCase(email).orElseThrow();
        assertNotEquals("Password123!", user.getPasswordHash());
        assertTrue(passwordEncoder.matches("Password123!", user.getPasswordHash()));
    }

    @Test
    void duplicateEmailRejectedCaseInsensitively() throws Exception {
        String email = uniqueEmail();
        register(email, "Password123!");
        Csrf csrf = csrf();
        mvc.perform(post("/api/auth/register")
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email.toUpperCase() + "\",\"password\":\"Password123!\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void registerCannotAssignRoleOrAdmin() throws Exception {
        String email = uniqueEmail();
        Csrf csrf = csrf();
        mvc.perform(post("/api/auth/register")
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"Password123!\",\"role\":\"ADMIN\",\"status\":\"DISABLED\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        var user = userRepository.findByEmailIgnoreCase(email).orElseThrow();
        assertEquals(UserRole.CUSTOMER, user.getRole());
        assertEquals(UserStatus.ACTIVE, user.getStatus());
    }

    @Test
    void loginSuccessReturnsTokenAndSafeUser() throws Exception {
        String email = uniqueEmail();
        register(email, "Password123!");
        Csrf csrf = csrf();

        mvc.perform(post("/api/auth/login")
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"Password123!\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken", not(emptyOrNullString())))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn", greaterThan(0)))
                .andExpect(jsonPath("$.user.email").value(email))
                .andExpect(jsonPath("$.user.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.user.password").doesNotExist())
                .andExpect(jsonPath("$.user.passwordHash").doesNotExist());
    }

    @Test
    void invalidCredentialsRejectedGenerically() throws Exception {
        String email = uniqueEmail();
        register(email, "Password123!");
        Csrf csrf = csrf();

        mvc.perform(post("/api/auth/login")
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"WrongPassword1!\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid email or password"));

        mvc.perform(post("/api/auth/login")
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"missing-" + email + "\",\"password\":\"WrongPassword1!\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid email or password"));
    }

    @Test
    void disabledUserCannotLoginOrUseExistingJwt() throws Exception {
        String email = uniqueEmail();
        register(email, "Password123!");
        String token = loginAndGetToken(email, "Password123!");

        UUID userId = userRepository.findByEmailIgnoreCase(email).orElseThrow().getId();
        jdbc.update("UPDATE users SET status = 'DISABLED' WHERE id = ?", userId);
        Csrf csrf = csrf();

        mvc.perform(post("/api/auth/login")
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"Password123!\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid email or password"));

        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void protectedEndpointsRejectMissingInvalidAndExpiredJwt() throws Exception {
        mvc.perform(get("/api/v1/accounts/me")).andExpect(status().isUnauthorized());

        mvc.perform(get("/api/v1/accounts/me").header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized());

        String expired = expiredToken();
        mvc.perform(get("/api/v1/accounts/me").header("Authorization", "Bearer " + expired))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void csrfProtectionRequiresTokenForUnsafeRequestsAndIssuesCookie() throws Exception {
        Csrf csrf = csrf();
        assertNotNull(csrf.cookie());
        assertEquals("XSRF-TOKEN", csrf.cookie().getName());
        assertFalse(csrf.token().isBlank());
        assertEquals("Lax", csrf.cookie().getAttribute("SameSite"));
        assertFalse(csrf.cookie().getSecure()); // local HTTP default; HTTPS deployments set APP_CSRF_COOKIE_SECURE=true

        // Missing CSRF token on state-changing endpoint -> 403
        mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"nobody@example.com\",\"password\":\"Password123!\"}"))
                .andExpect(status().isForbidden());

        // Wrong CSRF token -> 403
        mvc.perform(post("/api/auth/login")
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", "wrong-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"nobody@example.com\",\"password\":\"Password123!\"}"))
                .andExpect(status().isForbidden());

        // Correct double-submit token allows request through (auth still enforced by endpoint logic)
        mvc.perform(post("/api/auth/login")
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"nobody@example.com\",\"password\":\"Password123!\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void customerCannotAccessAdminOrAnalystEndpoints() throws Exception {
        String email = uniqueEmail();
        register(email, "Password123!");
        String token = loginAndGetToken(email, "Password123!");

        mvc.perform(get("/api/admin/ping").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/analyst/ping").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void userCannotAccessAnotherUsersAccountOrTransfer() throws Exception {
        String emailA = uniqueEmail();
        String emailB = uniqueEmail();
        register(emailA, "Password123!");
        register(emailB, "Password123!");
        String tokenA = loginAndGetToken(emailA, "Password123!");
        String tokenB = loginAndGetToken(emailB, "Password123!");
        Csrf csrf = csrf();

        MvcResult created = mvc.perform(post("/api/v1/accounts")
                        .param("currency", "LKR")
                        .header("Authorization", "Bearer " + tokenB)
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token()))
                .andExpect(status().isCreated())
                .andReturn();
        String body = created.getResponse().getContentAsString();
        String accountId = body.split("\"id\":\"")[1].split("\"")[0];

        mvc.perform(get("/api/v1/accounts/" + accountId).header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isNotFound());

        mvc.perform(get("/api/transfers/" + UUID.randomUUID()).header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isNotFound());
    }

    @Test
    void meRequiresAuthAndOwnershipCannotBeOverriddenByRequestData() throws Exception {
        String email = uniqueEmail();
        register(email, "Password123!");
        String token = loginAndGetToken(email, "Password123!");

        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());

        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.role").value("CUSTOMER"));

        mvc.perform(get("/api/v1/accounts/me")
                        .param("userId", UUID.randomUUID().toString())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    @Test
    void auditEventsRecordedForLoginAndDeniedAccess() throws Exception {
        String email = uniqueEmail();
        register(email, "Password123!");
        Csrf csrf = csrf();

        mvc.perform(post("/api/auth/login")
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"WrongPassword1!\"}"))
                .andExpect(status().isUnauthorized());

        mvc.perform(post("/api/auth/login")
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"Password123!\"}"))
                .andExpect(status().isOk());

        String token = loginAndGetToken(email, "Password123!");
        mvc.perform(get("/api/admin/nope").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());

        Integer failed = jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE event_type='AUTH_LOGIN_FAILED'", Integer.class);
        Integer success = jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE event_type='AUTH_LOGIN_SUCCESS'", Integer.class);
        Integer denied = jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE event_type='AUTHZ_DENIED'", Integer.class);
        assertTrue(failed != null && failed >= 1);
        assertTrue(success != null && success >= 2);
        assertTrue(denied != null && denied >= 1);
    }

    @Test
    void tamperedAndWronglySignedJwtRejected() throws Exception {
        String email = uniqueEmail();
        register(email, "Password123!");
        String validToken = loginAndGetToken(email, "Password123!");

        int last = validToken.length() - 1;
        String tampered = validToken.substring(0, last) + (validToken.charAt(last) == 'A' ? 'B' : 'A');
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + tampered))
                .andExpect(status().isUnauthorized());

        javax.crypto.SecretKey otherKey = io.jsonwebtoken.security.Keys.hmacShaKeyFor(
                "a-completely-different-signing-secret-32-bytes".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String wronglySigned = io.jsonwebtoken.Jwts.builder()
                .subject(UUID.randomUUID().toString())
                .issuedAt(java.util.Date.from(java.time.Instant.now()))
                .expiration(java.util.Date.from(java.time.Instant.now().plusSeconds(3600)))
                .signWith(otherKey)
                .compact();
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + wronglySigned))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void analystCannotAccessAdminEndpoint() throws Exception {
        String email = uniqueEmail();
        jdbc.update(
                "INSERT INTO users (email, password_hash, role, status) VALUES (?, ?, 'ANALYST', 'ACTIVE')",
                email,
                passwordEncoder.encode("Password123!")
        );
        Csrf csrf = csrf();
        MvcResult result = mvc.perform(post("/api/auth/login")
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"Password123!\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String token = result.getResponse().getContentAsString().split("\"accessToken\":\"")[1].split("\"")[0];

        mvc.perform(get("/api/admin/ping").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void unsafeAccountAndTransferRequestsRequireCsrf() throws Exception {
        String email = uniqueEmail();
        register(email, "Password123!");
        String token = loginAndGetToken(email, "Password123!");
        Csrf csrf = csrf();

        MvcResult created = mvc.perform(post("/api/v1/accounts")
                        .param("currency", "LKR")
                        .header("Authorization", "Bearer " + token)
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token()))
                .andExpect(status().isCreated())
                .andReturn();
        String accountId = created.getResponse().getContentAsString().split("\"id\":\"")[1].split("\"")[0];

        // Valid JWT alone is not enough: account creation without CSRF is rejected.
        mvc.perform(post("/api/v1/accounts")
                        .param("currency", "USD")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());

        // Transfer creation without CSRF is rejected before any business processing.
        String transferBody = "{\"senderAccountId\":\"" + accountId
                + "\",\"recipientAccountId\":\"" + UUID.randomUUID()
                + "\",\"amountMinor\":100}";
        mvc.perform(post("/api/transfers")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(transferBody))
                .andExpect(status().isForbidden());

        // With a valid CSRF token the request passes CSRF validation and is rejected only by input validation.
        mvc.perform(post("/api/transfers")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .header("Authorization", "Bearer " + token)
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void repeatedFailedLoginsAreRateLimited() throws Exception {
        String email = uniqueEmail();
        register(email, "Password123!");
        Csrf csrf = csrf();

        for (int i = 0; i < 5; i++) {
            loginAttempt(csrf, email, "WrongPassword1!")
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.message").value("Invalid email or password"));
        }

        // A correct password is still rejected while this email/client combination is locked.
        loginAttempt(csrf, email, "Password123!")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid email or password"));

        Integer limited = jdbc.queryForObject(
                "SELECT count(*) FROM audit_events WHERE event_type = 'AUTH_LOGIN_RATE_LIMITED'", Integer.class);
        assertTrue(limited != null && limited >= 1);
    }

    @Test
    void successfulLoginClearsFailedAttemptCounter() throws Exception {
        String email = uniqueEmail();
        register(email, "Password123!");
        Csrf csrf = csrf();

        for (int i = 0; i < 4; i++) {
            loginAttempt(csrf, email, "WrongPassword1!").andExpect(status().isUnauthorized());
        }
        loginAttempt(csrf, email, "Password123!").andExpect(status().isOk());
        for (int i = 0; i < 4; i++) {
            loginAttempt(csrf, email, "WrongPassword1!").andExpect(status().isUnauthorized());
        }
        loginAttempt(csrf, email, "Password123!").andExpect(status().isOk());
    }

    @Test
    void invalidJwtAttemptsAreAuditedWithoutLeakingDetails() throws Exception {
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Authentication required"));

        Integer denied = jdbc.queryForObject(
                "SELECT count(*) FROM audit_events WHERE event_type = 'AUTHN_DENIED' AND details LIKE '%reason=invalid_token%'",
                Integer.class);
        assertTrue(denied != null && denied >= 1);
    }

    @Test
    void oversizedRequestBodyIsRejectedBeforeAuthentication() throws Exception {
        Csrf csrf = csrf();
        String oversizedPassword = "x".repeat(1500);

        mvc.perform(post("/api/auth/login")
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"nobody@example.com\",\"password\":\"" + oversizedPassword + "\"}"))
                .andExpect(status().is(413))
                .andExpect(jsonPath("$.message").value("Request body exceeds the configured limit"));
    }

    private ResultActions loginAttempt(Csrf csrf, String email, String password) throws Exception {
        return mvc.perform(post("/api/auth/login")
                .cookie(csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"));
    }

    private void register(String email, String password) throws Exception {
        Csrf csrf = csrf();
        mvc.perform(post("/api/auth/register")
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isCreated());
    }

    private String loginAndGetToken(String email, String password) throws Exception {
        Csrf csrf = csrf();
        MvcResult result = mvc.perform(post("/api/auth/login")
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String body = result.getResponse().getContentAsString();
        return body.split("\"accessToken\":\"")[1].split("\"")[0];
    }

    private Csrf csrf() throws Exception {
        MvcResult result = mvc.perform(get("/api/auth/csrf"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token", not(emptyOrNullString())))
                .andExpect(jsonPath("$.headerName").value("X-XSRF-TOKEN"))
                .andReturn();
        String body = result.getResponse().getContentAsString();
        String token = body.split("\"token\":\"")[1].split("\"")[0];
        Cookie cookie = result.getResponse().getCookie("XSRF-TOKEN");
        return new Csrf(token, cookie);
    }

    private String expiredToken() {
        javax.crypto.SecretKey key = io.jsonwebtoken.security.Keys.hmacShaKeyFor(
                jwtSecret.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        java.time.Instant past = java.time.Instant.now().minusSeconds(3600);
        return io.jsonwebtoken.Jwts.builder()
                .subject(UUID.randomUUID().toString())
                .issuedAt(java.util.Date.from(past.minusSeconds(10)))
                .expiration(java.util.Date.from(past))
                .signWith(key)
                .compact();
    }

    private static String uniqueEmail() {
        return "auth-" + UUID.randomUUID() + "@example.com";
    }
}

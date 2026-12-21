package com.sentinelpay.backend.user.service;

import com.sentinelpay.backend.PostgresIntegrationTestSupport;
import com.sentinelpay.backend.user.entity.User;
import com.sentinelpay.backend.user.enums.UserRole;
import com.sentinelpay.backend.user.enums.UserStatus;
import com.sentinelpay.backend.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
class UserServiceIntegrationTests extends PostgresIntegrationTestSupport {

    @Autowired
    private UserService userService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void createUserPersistsNormalizedEmailEncodedPasswordAndDefaults() {
        String email = uniqueEmail();
        String rawPassword = "CorrectHorseBatteryStaple!";

        User created = userService.createUser("  " + email.toUpperCase() + "  ", rawPassword);
        User persisted = userRepository.findById(created.getId()).orElseThrow();

        assertEquals(email, persisted.getEmail());
        assertNotEquals(rawPassword, persisted.getPasswordHash());
        assertTrue(passwordEncoder.matches(rawPassword, persisted.getPasswordHash()));
        assertEquals(UserRole.CUSTOMER, persisted.getRole());
        assertEquals(UserStatus.ACTIVE, persisted.getStatus());
    }

    @Test
    void createUserRejectsExistingEmailRegardlessOfCase() {
        String email = uniqueEmail();
        userService.createUser(email, "first-password");
        long countBefore = userRepository.count();

        assertStatus(HttpStatus.CONFLICT,
                () -> userService.createUser(email.toUpperCase(), "second-password"));

        assertEquals(countBefore, userRepository.count());
    }

    @Test
    void createUserRejectsEmptyPasswordWithoutSaving() {
        String email = uniqueEmail();

        assertStatus(HttpStatus.BAD_REQUEST, () -> userService.createUser(email, ""));
        assertStatus(HttpStatus.BAD_REQUEST, () -> userService.createUser(email, null));

        assertFalse(userRepository.findByEmailIgnoreCase(email).isPresent());
    }

    @Test
    void findUserByIdAndNormalizedEmail() {
        String email = uniqueEmail();
        User created = userService.createUser(email, "password");

        assertEquals(created.getId(), userService.getUserById(created.getId()).getId());
        assertEquals(created.getId(), userService.getUserByEmail("  " + email.toUpperCase() + "  ").getId());
    }

    @Test
    void missingUsersRaiseNotFound() {
        assertStatus(HttpStatus.NOT_FOUND, () -> userService.getUserById(UUID.randomUUID()));
        assertStatus(HttpStatus.NOT_FOUND, () -> userService.getUserByEmail(uniqueEmail()));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void disableUserPersistsStatusAndIsIdempotent() {
        User created = userService.createUser(uniqueEmail(), "password");

        userService.disableUser(created.getId());
        assertEquals(UserStatus.DISABLED, userRepository.findById(created.getId()).orElseThrow().getStatus());

        userService.disableUser(created.getId());
        assertEquals(UserStatus.DISABLED, userRepository.findById(created.getId()).orElseThrow().getStatus());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void disableUserRejectsMissingId() {
        assertStatus(HttpStatus.NOT_FOUND, () -> userService.disableUser(UUID.randomUUID()));
    }

    @Test
    @WithMockUser(roles = "CUSTOMER")
    void nonAdminCannotDisableUsers() {
        User created = userService.createUser(uniqueEmail(), "password");

        assertThrows(AccessDeniedException.class, () -> userService.disableUser(created.getId()));

        assertEquals(UserStatus.ACTIVE, userRepository.findById(created.getId()).orElseThrow().getStatus());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void statusChangeIsAudited() {
        User created = userService.createUser(uniqueEmail(), "password");

        userService.disableUser(created.getId());

        assertTrue(jdbc.queryForObject(
                "SELECT count(*) FROM audit_events WHERE event_type = 'USER_DISABLED' AND details = ?",
                Integer.class,
                "targetUserId=" + created.getId()
        ) > 0);
    }

    private static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@example.com";
    }

    private static void assertStatus(HttpStatus expected, org.junit.jupiter.api.function.Executable action) {
        assertEquals(expected, assertThrows(ResponseStatusException.class, action).getStatusCode());
    }
}



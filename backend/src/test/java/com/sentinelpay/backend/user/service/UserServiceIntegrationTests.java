package com.sentinelpay.backend.user.service;

import com.sentinelpay.backend.PostgresIntegrationTestSupport;
import com.sentinelpay.backend.TestPasswordEncoderConfiguration;
import com.sentinelpay.backend.user.entity.User;
import com.sentinelpay.backend.user.enums.UserRole;
import com.sentinelpay.backend.user.enums.UserStatus;
import com.sentinelpay.backend.user.repository.UserRepository;
import org.apache.coyote.BadRequestException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(TestPasswordEncoderConfiguration.class)
class UserServiceIntegrationTests extends PostgresIntegrationTestSupport {

    @Autowired
    private UserService userService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void createUserPersistsNormalizedEmailEncodedPasswordAndDefaults() throws BadRequestException {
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
    void createUserRejectsExistingEmailRegardlessOfCase() throws BadRequestException {
        String email = uniqueEmail();
        userService.createUser(email, "first-password");
        long countBefore = userRepository.count();

        assertThrows(BadRequestException.class,
                () -> userService.createUser(email.toUpperCase(), "second-password"));

        assertEquals(countBefore, userRepository.count());
    }

    @Test
    void createUserRejectsEmptyPasswordWithoutSaving() {
        String email = uniqueEmail();

        assertThrows(BadRequestException.class, () -> userService.createUser(email, ""));
        assertThrows(BadRequestException.class, () -> userService.createUser(email, null));

        assertFalse(userRepository.findByEmail(email).isPresent());
    }

    @Test
    void findUserByIdAndNormalizedEmail() throws BadRequestException {
        String email = uniqueEmail();
        User created = userService.createUser(email, "password");

        assertEquals(created.getId(), userService.getUserById(created.getId()).getId());
        assertEquals(created.getId(), userService.getUserByEmail("  " + email.toUpperCase() + "  ").getId());
    }

    @Test
    void missingUsersRaiseUsernameNotFoundException() {
        assertThrows(UsernameNotFoundException.class, () -> userService.getUserById(UUID.randomUUID()));
        assertThrows(UsernameNotFoundException.class, () -> userService.getUserByEmail(uniqueEmail()));
    }

    @Test
    void disableUserPersistsStatusAndIsIdempotent() throws BadRequestException {
        User created = userService.createUser(uniqueEmail(), "password");

        userService.disableUser(created.getId());
        assertEquals(UserStatus.DISABLED, userRepository.findById(created.getId()).orElseThrow().getStatus());

        userService.disableUser(created.getId());
        assertEquals(UserStatus.DISABLED, userRepository.findById(created.getId()).orElseThrow().getStatus());
    }

    @Test
    void disableUserRejectsMissingId() {
        assertThrows(UsernameNotFoundException.class, () -> userService.disableUser(UUID.randomUUID()));
    }

    private static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@example.com";
    }

}

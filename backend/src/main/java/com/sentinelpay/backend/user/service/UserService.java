package com.sentinelpay.backend.user.service;

import com.sentinelpay.backend.user.entity.User;
import com.sentinelpay.backend.user.enums.UserRole;
import com.sentinelpay.backend.user.enums.UserStatus;
// TODO: NEED TO IMPLEMENT THESE CLASSES
//import com.sentinelpay.backend.user.exception.EmailAlreadyUsedException;
//import com.sentinelpay.backend.user.exception.UserNotFoundException;
import com.sentinelpay.backend.user.repository.UserRepository;
import org.apache.coyote.BadRequestException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.UUID;

@Service
public class UserService{

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;


    public UserService(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional(readOnly = true)
    public User getUserById(UUID id){
        return userRepository.findById(id).orElseThrow(() -> new UsernameNotFoundException(id.toString()));
    }

    @Transactional(readOnly = true)
    public User getUserByEmail(String email){
        String normalizedEmail = normalizeEmail(email);
        return userRepository.findByEmail(normalizedEmail).orElseThrow(() -> new UsernameNotFoundException(normalizedEmail));
    }

    @Transactional
    public User createUser(String email, String rawPassword) throws BadRequestException {
        String normalizedEmail = normalizeEmail(email);

        if(rawPassword == null || rawPassword.isEmpty()){
            throw new BadRequestException("Password cannot be empty");
        }
        if(userRepository.findByEmail(normalizedEmail).isPresent()){
            throw new BadRequestException("Email already exists");
        }

        User user = new User();
        user.setEmail(normalizedEmail);
        user.setPasswordHash(passwordEncoder.encode(rawPassword));
        user.setRole(UserRole.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);

        return userRepository.save(user);
    }

    @Transactional
    public void disableUser(UUID id){
        User user = userRepository.findById(id).orElseThrow(() -> new UsernameNotFoundException(id.toString()));
        if(user.getStatus().equals(UserStatus.DISABLED)){
            return;
        }
        user.setStatus(UserStatus.DISABLED);
    }

    //helper function
    public static String normalizeEmail(String email){
        if(email == null){
            throw new IllegalArgumentException("Email cannot be null");
        }
        String trimmed = email.trim().toLowerCase(Locale.ROOT);
        if(trimmed.isEmpty()){
            throw new IllegalArgumentException("Email cannot be empty");
        }
        return trimmed;
    }
}
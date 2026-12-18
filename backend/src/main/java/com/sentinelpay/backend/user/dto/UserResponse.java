package com.sentinelpay.backend.user.dto;

import com.sentinelpay.backend.user.entity.User;
import com.sentinelpay.backend.user.enums.UserRole;
import com.sentinelpay.backend.user.enums.UserStatus;

import java.util.UUID;

public record UserResponse(
        UUID id,
        String email,
        UserRole role,
        UserStatus status
) {
    public static UserResponse from(User user) {
        return new UserResponse(
                user.getId(),
                user.getEmail(),
                user.getRole(),
                user.getStatus()
        );
    }
}

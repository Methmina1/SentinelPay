package com.sentinelpay.backend.security;

import com.sentinelpay.backend.user.enums.UserRole;
import com.sentinelpay.backend.user.enums.UserStatus;

import java.security.Principal;
import java.util.UUID;

public final class AuthenticatedUserPrincipal implements Principal {

    private final UUID userId;
    private final String email;
    private final UserRole role;
    private final UserStatus status;

    public AuthenticatedUserPrincipal(UUID userId, String email, UserRole role, UserStatus status) {
        this.userId = userId;
        this.email = email;
        this.role = role;
        this.status = status;
    }

    @Override
    public String getName() {
        return userId.toString();
    }

    public UUID getUserId() {
        return userId;
    }

    public String getEmail() {
        return email;
    }

    public UserRole getRole() {
        return role;
    }

    public UserStatus getStatus() {
        return status;
    }

    public boolean isActive() {
        return status == UserStatus.ACTIVE;
    }
}

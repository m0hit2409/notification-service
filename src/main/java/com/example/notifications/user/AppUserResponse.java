package com.example.notifications.user;

import java.time.Instant;

public record AppUserResponse(Long id, String username, Role role, Long tenantId, Instant createdAt) {

    public static AppUserResponse from(AppUser user) {
        return new AppUserResponse(user.getId(), user.getUsername(), user.getRole(), user.getTenantId(), user.getCreatedAt());
    }
}

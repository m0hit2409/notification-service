package com.example.notifications.tenant;

import jakarta.validation.constraints.NotBlank;

public record CreateTenantRequest(@NotBlank String name) {
}

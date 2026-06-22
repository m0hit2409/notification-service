package com.example.notifications.tenant;

// Fields are nullable by design - PATCH semantics, only supplied fields are applied
public record UpdateTenantRequest(String name, TenantStatus status) {
}

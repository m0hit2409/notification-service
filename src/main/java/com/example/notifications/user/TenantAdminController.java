package com.example.notifications.user;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/admins")
@PreAuthorize("hasRole('PLATFORM_ADMIN')")
@Tag(name = "Tenant Admins", description = "Provision tenant admin accounts (platform admin)")
public class TenantAdminController {

    private final UserService userService;

    public TenantAdminController(UserService userService) {
        this.userService = userService;
    }

    @PostMapping
    public ResponseEntity<AppUserResponse> create(@PathVariable Long tenantId,
                                                    @Valid @RequestBody CreateTenantAdminRequest request) {
        AppUser user = userService.createTenantAdmin(tenantId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(AppUserResponse.from(user));
    }
}

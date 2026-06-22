package com.example.notifications.user;

import com.example.notifications.common.ForbiddenException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.List;

// The authenticated principal - wraps AppUser, doubles as the tenant-scoping source of truth
public class AppUserPrincipal implements UserDetails {

    private final Long userId;
    private final String username;
    private final String passwordHash;
    private final Role role;
    private final Long tenantId;

    public AppUserPrincipal(AppUser user) {
        this.userId = user.getId();
        this.username = user.getUsername();
        this.passwordHash = user.getPasswordHash();
        this.role = user.getRole();
        this.tenantId = user.getTenantId();
    }

    public Long getUserId() {
        return userId;
    }

    public Role getRole() {
        return role;
    }

    public Long getTenantId() {
        return tenantId;
    }

    // Tenant-scoped endpoints must call this instead of trusting any client-supplied tenant id
    public Long requireTenantId() {
        if (tenantId == null) {
            throw new ForbiddenException("Principal has no tenant context: " + username);
        }
        return tenantId;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public String getUsername() {
        return username;
    }
}

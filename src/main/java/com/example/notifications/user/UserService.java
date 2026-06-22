package com.example.notifications.user;

import com.example.notifications.common.ConflictException;
import com.example.notifications.common.NotFoundException;
import com.example.notifications.tenant.TenantRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class UserService {

    private final AppUserRepository appUserRepository;
    private final TenantRepository tenantRepository;
    private final PasswordEncoder passwordEncoder;

    public UserService(AppUserRepository appUserRepository, TenantRepository tenantRepository,
                        PasswordEncoder passwordEncoder) {
        this.appUserRepository = appUserRepository;
        this.tenantRepository = tenantRepository;
        this.passwordEncoder = passwordEncoder;
    }

    public AppUser createTenantAdmin(Long tenantId, CreateTenantAdminRequest request) {
        if (!tenantRepository.existsById(tenantId)) {
            throw NotFoundException.of("Tenant", tenantId);
        }
        if (appUserRepository.existsByUsername(request.username())) {
            throw new ConflictException("Username already taken: " + request.username());
        }
        AppUser user = new AppUser(request.username(), passwordEncoder.encode(request.password()),
                Role.TENANT_ADMIN, tenantId);
        return appUserRepository.save(user);
    }
}

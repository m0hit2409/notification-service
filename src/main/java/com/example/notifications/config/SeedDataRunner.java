package com.example.notifications.config;

import com.example.notifications.tenant.Tenant;
import com.example.notifications.tenant.TenantRepository;
import com.example.notifications.user.AppUser;
import com.example.notifications.user.AppUserRepository;
import com.example.notifications.user.Role;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
public class SeedDataRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SeedDataRunner.class);

    private final AppUserRepository appUserRepository;
    private final TenantRepository tenantRepository;
    private final PasswordEncoder passwordEncoder;

    public SeedDataRunner(AppUserRepository appUserRepository, TenantRepository tenantRepository,
                           PasswordEncoder passwordEncoder) {
        this.appUserRepository = appUserRepository;
        this.tenantRepository = tenantRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (appUserRepository.countByRole(Role.PLATFORM_ADMIN) == 0) {
            appUserRepository.save(new AppUser("platformadmin",
                    passwordEncoder.encode("platformadmin123"), Role.PLATFORM_ADMIN, null));
            log.info("Seeded platform admin -> username=platformadmin password=platformadmin123");
        }

        if (tenantRepository.count() == 0) {
            Tenant tenant = tenantRepository.save(new Tenant("Acme Corp"));
            appUserRepository.save(new AppUser("acmeadmin",
                    passwordEncoder.encode("acmeadmin123"), Role.TENANT_ADMIN, tenant.getId()));
            log.info("Seeded demo tenant '{}' (id={}) -> username=acmeadmin password=acmeadmin123",
                    tenant.getName(), tenant.getId());
        }
    }
}

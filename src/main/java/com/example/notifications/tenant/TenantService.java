package com.example.notifications.tenant;

import com.example.notifications.common.NotFoundException;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class TenantService {

    private final TenantRepository tenantRepository;

    public TenantService(TenantRepository tenantRepository) {
        this.tenantRepository = tenantRepository;
    }

    public Tenant create(CreateTenantRequest request) {
        return tenantRepository.save(new Tenant(request.name()));
    }

    public List<Tenant> list() {
        return tenantRepository.findAll();
    }

    public Tenant get(Long id) {
        return tenantRepository.findById(id).orElseThrow(() -> NotFoundException.of("Tenant", id));
    }

    public Tenant update(Long id, UpdateTenantRequest request) {
        Tenant tenant = get(id);
        if (request.name() != null) {
            tenant.setName(request.name());
        }
        if (request.status() != null) {
            tenant.setStatus(request.status());
        }
        return tenantRepository.save(tenant);
    }
}

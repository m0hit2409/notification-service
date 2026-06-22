package com.example.notifications.template;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface TemplateRepository extends JpaRepository<Template, Long> {

    Optional<Template> findByIdAndTenantId(Long id, Long tenantId);

    List<Template> findByTenantId(Long tenantId);

    boolean existsByTenantIdAndName(Long tenantId, String name);
}

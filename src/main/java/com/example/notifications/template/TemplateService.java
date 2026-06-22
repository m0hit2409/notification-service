package com.example.notifications.template;

import com.example.notifications.common.ConflictException;
import com.example.notifications.common.NotFoundException;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class TemplateService {

    private final TemplateRepository templateRepository;

    public TemplateService(TemplateRepository templateRepository) {
        this.templateRepository = templateRepository;
    }

    public Template create(Long tenantId, CreateTemplateRequest request) {
        if (templateRepository.existsByTenantIdAndName(tenantId, request.name())) {
            throw new ConflictException("Template name already in use: " + request.name());
        }
        Template template = new Template(tenantId, request.name(), request.channel(),
                request.subject(), request.body());
        return templateRepository.save(template);
    }

    public List<Template> list(Long tenantId) {
        return templateRepository.findByTenantId(tenantId);
    }

    public Template get(Long tenantId, Long id) {
        return templateRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> NotFoundException.of("Template", id));
    }

    public Template update(Long tenantId, Long id, UpdateTemplateRequest request) {
        Template template = get(tenantId, id);
        template.update(request.subject(), request.body());
        return templateRepository.save(template);
    }

    public void delete(Long tenantId, Long id) {
        Template template = get(tenantId, id);
        template.setActive(false);
        templateRepository.save(template);
    }
}

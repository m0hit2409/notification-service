package com.example.notifications.template;

import com.example.notifications.user.AppUserPrincipal;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/templates")
@PreAuthorize("hasRole('TENANT_ADMIN')")
@Tag(name = "Templates", description = "Tenant-defined templates with {{variable}} substitution (tenant admin)")
public class TemplateController {

    private final TemplateService templateService;

    public TemplateController(TemplateService templateService) {
        this.templateService = templateService;
    }

    @PostMapping
    public ResponseEntity<TemplateResponse> create(@AuthenticationPrincipal AppUserPrincipal principal,
                                                      @Valid @RequestBody CreateTemplateRequest request) {
        Template template = templateService.create(principal.requireTenantId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(TemplateResponse.from(template));
    }

    @GetMapping
    public List<TemplateResponse> list(@AuthenticationPrincipal AppUserPrincipal principal) {
        return templateService.list(principal.requireTenantId()).stream().map(TemplateResponse::from).toList();
    }

    @GetMapping("/{id}")
    public TemplateResponse get(@AuthenticationPrincipal AppUserPrincipal principal, @PathVariable Long id) {
        return TemplateResponse.from(templateService.get(principal.requireTenantId(), id));
    }

    @PutMapping("/{id}")
    public TemplateResponse update(@AuthenticationPrincipal AppUserPrincipal principal, @PathVariable Long id,
                                     @Valid @RequestBody UpdateTemplateRequest request) {
        return TemplateResponse.from(templateService.update(principal.requireTenantId(), id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AppUserPrincipal principal, @PathVariable Long id) {
        templateService.delete(principal.requireTenantId(), id);
        return ResponseEntity.noContent().build();
    }
}

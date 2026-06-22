package com.example.notifications.ratelimit;

import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/limit-ceiling")
@PreAuthorize("hasRole('PLATFORM_ADMIN')")
public class LimitCeilingController {

    private final RateLimitService rateLimitService;

    public LimitCeilingController(RateLimitService rateLimitService) {
        this.rateLimitService = rateLimitService;
    }

    @GetMapping
    public List<LimitCeilingResponse> list(@PathVariable Long tenantId) {
        return rateLimitService.listCeilings(tenantId).stream().map(LimitCeilingResponse::from).toList();
    }

    @PutMapping
    public LimitCeilingResponse update(@PathVariable Long tenantId, @Valid @RequestBody UpdateLimitCeilingRequest request) {
        TenantLimitCeiling ceiling = rateLimitService.setCeiling(tenantId, request.channel(), request.capacity(),
                request.refillPerSecond());
        return LimitCeilingResponse.from(ceiling);
    }
}

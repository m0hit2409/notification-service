package com.example.notifications.ratelimit;

import com.example.notifications.channel.Channel;
import com.example.notifications.user.AppUserPrincipal;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.List;

@RestController
@RequestMapping("/api/v1/rate-limits")
@PreAuthorize("hasRole('TENANT_ADMIN')")
@Tag(name = "Rate Limits", description = "Per-tenant, per-channel rate limits, bounded by the platform ceiling (tenant admin)")
public class RateLimitController {

    private final RateLimitService rateLimitService;

    public RateLimitController(RateLimitService rateLimitService) {
        this.rateLimitService = rateLimitService;
    }

    @GetMapping
    public List<RateLimitResponse> list(@AuthenticationPrincipal AppUserPrincipal principal) {
        Long tenantId = principal.requireTenantId();
        return Arrays.stream(Channel.values())
                .map(channel -> RateLimitResponse.of(channel, rateLimitService.getEffectiveLimit(tenantId, channel)))
                .toList();
    }

    @PutMapping("/{channel}")
    public RateLimitResponse update(@AuthenticationPrincipal AppUserPrincipal principal, @PathVariable Channel channel,
                                      @Valid @RequestBody UpdateRateLimitRequest request) {
        Long tenantId = principal.requireTenantId();
        rateLimitService.setTenantLimit(tenantId, channel, request.capacity(), request.refillPerSecond());
        return RateLimitResponse.of(channel, rateLimitService.getEffectiveLimit(tenantId, channel));
    }
}

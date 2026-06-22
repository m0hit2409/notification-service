package com.example.notifications.channel;

import com.example.notifications.user.AppUserPrincipal;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/channels")
@PreAuthorize("hasRole('TENANT_ADMIN')")
public class ChannelConfigController {

    private final ChannelConfigService channelConfigService;

    public ChannelConfigController(ChannelConfigService channelConfigService) {
        this.channelConfigService = channelConfigService;
    }

    @GetMapping
    public List<ChannelConfigResponse> list(@AuthenticationPrincipal AppUserPrincipal principal) {
        return channelConfigService.list(principal.requireTenantId());
    }

    @PutMapping("/{channel}")
    public ChannelConfigResponse update(@AuthenticationPrincipal AppUserPrincipal principal,
                                          @PathVariable Channel channel,
                                          @Valid @RequestBody UpdateChannelConfigRequest request) {
        return channelConfigService.update(principal.requireTenantId(), channel, request);
    }
}

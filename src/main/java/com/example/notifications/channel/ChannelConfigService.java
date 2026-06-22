package com.example.notifications.channel;

import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.List;

@Service
public class ChannelConfigService {

    private final ChannelConfigRepository channelConfigRepository;

    public ChannelConfigService(ChannelConfigRepository channelConfigRepository) {
        this.channelConfigRepository = channelConfigRepository;
    }

    // Absence of a row means "enabled" - tenants don't have to opt in to every channel up front
    public boolean isEnabled(Long tenantId, Channel channel) {
        return channelConfigRepository.findByTenantIdAndChannel(tenantId, channel)
                .map(ChannelConfig::isEnabled)
                .orElse(true);
    }

    public List<ChannelConfigResponse> list(Long tenantId) {
        List<ChannelConfig> configured = channelConfigRepository.findByTenantId(tenantId);
        return Arrays.stream(Channel.values())
                .map(channel -> configured.stream()
                        .filter(c -> c.getChannel() == channel)
                        .findFirst()
                        .map(ChannelConfigResponse::from)
                        .orElse(ChannelConfigResponse.defaultEnabled(channel)))
                .toList();
    }

    public ChannelConfigResponse update(Long tenantId, Channel channel, UpdateChannelConfigRequest request) {
        ChannelConfig config = channelConfigRepository.findByTenantIdAndChannel(tenantId, channel)
                .orElseGet(() -> new ChannelConfig(tenantId, channel, true));
        config.setEnabled(request.enabled());
        return ChannelConfigResponse.from(channelConfigRepository.save(config));
    }
}

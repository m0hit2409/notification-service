package com.example.notifications.channel;

import java.time.Instant;

public record ChannelConfigResponse(Channel channel, boolean enabled, Instant updatedAt) {

    public static ChannelConfigResponse from(ChannelConfig config) {
        return new ChannelConfigResponse(config.getChannel(), config.isEnabled(), config.getUpdatedAt());
    }

    public static ChannelConfigResponse defaultEnabled(Channel channel) {
        return new ChannelConfigResponse(channel, true, null);
    }
}

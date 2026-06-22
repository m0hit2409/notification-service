package com.example.notifications.ratelimit;

import com.example.notifications.channel.Channel;

public record TenantChannelKey(Long tenantId, Channel channel) {
}

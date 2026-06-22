package com.example.notifications.dispatch;

import com.example.notifications.channel.Channel;

public record TenantChannelKey(Long tenantId, Channel channel) {
}

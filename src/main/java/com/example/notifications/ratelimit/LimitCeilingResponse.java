package com.example.notifications.ratelimit;

import com.example.notifications.channel.Channel;

public record LimitCeilingResponse(Channel channel, int capacity, double refillPerSecond) {

    public static LimitCeilingResponse from(TenantLimitCeiling ceiling) {
        return new LimitCeilingResponse(ceiling.getChannel(), ceiling.getCapacity(), ceiling.getRefillPerSecond());
    }
}

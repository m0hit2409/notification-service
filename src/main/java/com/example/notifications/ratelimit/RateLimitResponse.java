package com.example.notifications.ratelimit;

import com.example.notifications.channel.Channel;

public record RateLimitResponse(Channel channel, int capacity, double refillPerSecond) {

    public static RateLimitResponse of(Channel channel, RateLimitValue value) {
        return new RateLimitResponse(channel, value.capacity(), value.refillPerSecond());
    }
}

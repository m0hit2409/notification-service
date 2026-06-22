package com.example.notifications.ratelimit;

import com.example.notifications.channel.Channel;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;

// channel omitted/null = applies as the fallback ceiling across all of the tenant's channels
public record UpdateLimitCeilingRequest(Channel channel, @Min(1) int capacity, @Positive double refillPerSecond) {
}

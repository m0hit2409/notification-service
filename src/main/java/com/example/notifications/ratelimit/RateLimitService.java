package com.example.notifications.ratelimit;

import com.example.notifications.channel.Channel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class RateLimitService {

    private final TenantRateLimitRepository tenantRateLimitRepository;
    private final TenantLimitCeilingRepository tenantLimitCeilingRepository;
    private final ApplicationEventPublisher eventPublisher;

    @Value("${ratelimit.default-capacity}")
    private int appDefaultCapacity;

    @Value("${ratelimit.default-refill-per-second}")
    private double appDefaultRefillPerSecond;

    public RateLimitService(TenantRateLimitRepository tenantRateLimitRepository,
                             TenantLimitCeilingRepository tenantLimitCeilingRepository,
                             ApplicationEventPublisher eventPublisher) {
        this.tenantRateLimitRepository = tenantRateLimitRepository;
        this.tenantLimitCeilingRepository = tenantLimitCeilingRepository;
        this.eventPublisher = eventPublisher;
    }

    // Specific-channel ceiling -> ALL-channels ceiling -> application-wide default
    public RateLimitValue getCeiling(Long tenantId, Channel channel) {
        return tenantLimitCeilingRepository.findByTenantIdAndChannel(tenantId, channel)
                .or(() -> tenantLimitCeilingRepository.findByTenantIdAndChannel(tenantId, null))
                .map(TenantLimitCeiling::toValue)
                .orElseGet(() -> new RateLimitValue(appDefaultCapacity, appDefaultRefillPerSecond));
    }

    // Specific-channel tenant config -> ALL-channels tenant config -> the tenant's ceiling
    public RateLimitValue getEffectiveLimit(Long tenantId, Channel channel) {
        return tenantRateLimitRepository.findByTenantIdAndChannel(tenantId, channel)
                .or(() -> tenantRateLimitRepository.findByTenantIdAndChannel(tenantId, null))
                .map(TenantRateLimit::toValue)
                .orElseGet(() -> getCeiling(tenantId, channel));
    }

    public List<TenantLimitCeiling> listCeilings(Long tenantId) {
        return tenantLimitCeilingRepository.findByTenantId(tenantId);
    }

    public TenantLimitCeiling setCeiling(Long tenantId, Channel channel, int capacity, double refillPerSecond) {
        TenantLimitCeiling ceiling = tenantLimitCeilingRepository.findByTenantIdAndChannel(tenantId, channel)
                .orElseGet(() -> new TenantLimitCeiling(tenantId, channel));
        ceiling.update(capacity, refillPerSecond);
        TenantLimitCeiling saved = tenantLimitCeilingRepository.save(ceiling);
        eventPublisher.publishEvent(new RateLimitConfigChangedEvent(tenantId, channel));
        return saved;
    }

    public TenantRateLimit setTenantLimit(Long tenantId, Channel channel, int capacity, double refillPerSecond) {
        RateLimitValue ceiling = getCeiling(tenantId, channel);
        if (capacity > ceiling.capacity() || refillPerSecond > ceiling.refillPerSecond()) {
            throw new IllegalArgumentException(
                    "Requested limit exceeds the platform ceiling for this tenant/channel: ceiling capacity="
                            + ceiling.capacity() + ", refillPerSecond=" + ceiling.refillPerSecond());
        }
        TenantRateLimit rateLimit = tenantRateLimitRepository.findByTenantIdAndChannel(tenantId, channel)
                .orElseGet(() -> new TenantRateLimit(tenantId, channel));
        rateLimit.update(capacity, refillPerSecond);
        TenantRateLimit saved = tenantRateLimitRepository.save(rateLimit);
        eventPublisher.publishEvent(new RateLimitConfigChangedEvent(tenantId, channel));
        return saved;
    }
}

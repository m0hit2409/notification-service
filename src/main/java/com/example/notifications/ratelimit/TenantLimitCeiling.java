package com.example.notifications.ratelimit;

import com.example.notifications.channel.Channel;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "tenant_limit_ceiling")
public class TenantLimitCeiling {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    // null = applies to all channels for this tenant
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private Channel channel;

    @Column(nullable = false)
    private int capacity;

    @Column(name = "refill_per_second", nullable = false)
    private double refillPerSecond;

    protected TenantLimitCeiling() {
    }

    public TenantLimitCeiling(Long tenantId, Channel channel) {
        this.tenantId = tenantId;
        this.channel = channel;
    }

    public void update(int capacity, double refillPerSecond) {
        this.capacity = capacity;
        this.refillPerSecond = refillPerSecond;
    }

    public Long getId() {
        return id;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public Channel getChannel() {
        return channel;
    }

    public int getCapacity() {
        return capacity;
    }

    public double getRefillPerSecond() {
        return refillPerSecond;
    }

    public RateLimitValue toValue() {
        return new RateLimitValue(capacity, refillPerSecond);
    }
}

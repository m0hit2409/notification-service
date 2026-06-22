package com.example.notifications.ratelimit;

import com.example.notifications.channel.Channel;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface TenantRateLimitRepository extends JpaRepository<TenantRateLimit, Long> {

    Optional<TenantRateLimit> findByTenantIdAndChannel(Long tenantId, Channel channel);

    List<TenantRateLimit> findByTenantId(Long tenantId);
}

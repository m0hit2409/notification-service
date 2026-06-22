package com.example.notifications.ratelimit;

import com.example.notifications.channel.Channel;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface TenantLimitCeilingRepository extends JpaRepository<TenantLimitCeiling, Long> {

    Optional<TenantLimitCeiling> findByTenantIdAndChannel(Long tenantId, Channel channel);

    List<TenantLimitCeiling> findByTenantId(Long tenantId);
}

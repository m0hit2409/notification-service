package com.example.notifications.channel;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ChannelConfigRepository extends JpaRepository<ChannelConfig, Long> {

    Optional<ChannelConfig> findByTenantIdAndChannel(Long tenantId, Channel channel);

    List<ChannelConfig> findByTenantId(Long tenantId);
}

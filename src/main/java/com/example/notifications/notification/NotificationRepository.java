package com.example.notifications.notification;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

    Optional<Notification> findByTenantIdAndIdempotencyKey(Long tenantId, String idempotencyKey);

    Optional<Notification> findByIdAndTenantId(Long id, Long tenantId);

    List<Notification> findByStatusAndUpdatedAtBefore(NotificationStatus status, Instant cutoff);

    // CAS-style atomic claim: 0 rows affected means another poll cycle/thread already won.
    // This is the sole mechanism preventing duplicate delivery on retry - see DECISIONS.md.
    @Transactional
    @Modifying
    @Query("UPDATE Notification n SET n.status = :newStatus, n.version = n.version + 1, n.updatedAt = :now "
            + "WHERE n.id = :id AND n.version = :version")
    int claim(@Param("id") Long id, @Param("version") long version, @Param("newStatus") NotificationStatus newStatus,
              @Param("now") Instant now);
}

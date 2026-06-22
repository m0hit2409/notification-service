package com.example.notifications.dispatch;

import com.example.notifications.notification.Notification;
import com.example.notifications.notification.NotificationRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Component
public class RoundRobinByTenantSelection implements JobSelectionStrategy {

    // Caps each tenant's share of a single poll cycle so one large backlog can't starve others
    private static final String RANKED_ID_QUERY = """
            SELECT id FROM (
                SELECT n.id AS id, n.created_at AS created_at,
                       ROW_NUMBER() OVER (PARTITION BY n.tenant_id ORDER BY n.created_at) AS rn
                FROM notification n
                WHERE n.status IN ('PENDING', 'RETRY_SCHEDULED') AND n.next_attempt_at <= ?1
            ) ranked
            WHERE rn <= ?2
            ORDER BY rn, created_at
            LIMIT ?3
            """;

    @PersistenceContext
    private EntityManager entityManager;

    @Value("${dispatch.max-per-tenant-per-cycle}")
    private int maxPerTenantPerCycle;

    private final NotificationRepository notificationRepository;

    public RoundRobinByTenantSelection(NotificationRepository notificationRepository) {
        this.notificationRepository = notificationRepository;
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<Notification> selectDueJobs(Instant now, int batchSize) {
        List<Number> rankedIds = entityManager.createNativeQuery(RANKED_ID_QUERY)
                .setParameter(1, now)
                .setParameter(2, maxPerTenantPerCycle)
                .setParameter(3, batchSize)
                .getResultList();
        if (rankedIds.isEmpty()) {
            return List.of();
        }
        List<Long> orderedIds = rankedIds.stream().map(Number::longValue).toList();

        // findAllById doesn't preserve order - re-sort to keep the fairness ranking intact
        Map<Long, Notification> byId = new LinkedHashMap<>();
        notificationRepository.findAllById(orderedIds).forEach(n -> byId.put(n.getId(), n));
        return orderedIds.stream().map(byId::get).filter(Objects::nonNull).toList();
    }
}

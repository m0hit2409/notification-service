package com.example.notifications.delivery;

import com.example.notifications.channel.Channel;
import com.example.notifications.notification.NotificationRepository;
import com.example.notifications.notification.NotificationStatus;
import org.springframework.stereotype.Service;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@Service
public class DeliveryReportService {

    private final NotificationRepository notificationRepository;

    public DeliveryReportService(NotificationRepository notificationRepository) {
        this.notificationRepository = notificationRepository;
    }

    public ReportSummary summarize(Long tenantId, ReportFilter filter) {
        List<Object[]> rows = notificationRepository.aggregateStatusCounts(tenantId, filter.channel(), filter.from(), filter.to());
        Map<Channel, Map<NotificationStatus, Long>> result = new EnumMap<>(Channel.class);
        for (Object[] row : rows) {
            Channel channel = (Channel) row[0];
            NotificationStatus status = (NotificationStatus) row[1];
            Long count = (Long) row[2];
            result.computeIfAbsent(channel, c -> new EnumMap<>(NotificationStatus.class)).put(status, count);
        }
        return new ReportSummary(result);
    }
}

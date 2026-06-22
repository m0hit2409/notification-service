package com.example.notifications.delivery;

import com.example.notifications.channel.Channel;
import com.example.notifications.notification.NotificationStatus;

import java.util.Map;

public record ReportSummary(Map<Channel, Map<NotificationStatus, Long>> countsByChannelAndStatus) {
}

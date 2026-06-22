package com.example.notifications.delivery;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface NotificationStatusEventRepository extends JpaRepository<NotificationStatusEvent, Long> {

    List<NotificationStatusEvent> findByNotificationIdOrderByOccurredAtAsc(Long notificationId);
}

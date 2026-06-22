package com.example.notifications.notification;

import com.example.notifications.channel.Channel;

import java.time.Instant;

public record NotificationFilter(NotificationStatus status, Channel channel, Instant from, Instant to) {
}

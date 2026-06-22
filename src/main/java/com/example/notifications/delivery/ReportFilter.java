package com.example.notifications.delivery;

import com.example.notifications.channel.Channel;

import java.time.Instant;

public record ReportFilter(Channel channel, Instant from, Instant to) {
}

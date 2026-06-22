package com.example.notifications.channel;

public record SendContext(String recipient, String renderedSubject, String renderedBody) {
}

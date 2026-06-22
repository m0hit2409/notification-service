package com.example.notifications.notification;

import com.example.notifications.template.Template;

import java.util.Map;

public record NotificationValidationContext(Template template, String recipient, Map<String, String> variables) {
}

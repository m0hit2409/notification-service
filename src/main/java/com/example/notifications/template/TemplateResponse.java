package com.example.notifications.template;

import com.example.notifications.channel.Channel;

import java.time.Instant;
import java.util.Set;

public record TemplateResponse(Long id, String name, Channel channel, String subject, String body,
                                boolean active, Set<String> variableNames, Instant createdAt, Instant updatedAt) {

    public static TemplateResponse from(Template template) {
        return new TemplateResponse(template.getId(), template.getName(), template.getChannel(),
                template.getSubject(), template.getBody(), template.isActive(),
                template.extractVariableNames(), template.getCreatedAt(), template.getUpdatedAt());
    }
}

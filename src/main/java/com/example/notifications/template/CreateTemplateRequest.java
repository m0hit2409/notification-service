package com.example.notifications.template;

import com.example.notifications.channel.Channel;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record CreateTemplateRequest(
        @NotBlank String name,
        @NotNull Channel channel,
        String subject,
        @NotBlank String body) {
}

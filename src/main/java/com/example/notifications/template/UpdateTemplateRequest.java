package com.example.notifications.template;

import jakarta.validation.constraints.NotBlank;

public record UpdateTemplateRequest(String subject, @NotBlank String body) {
}

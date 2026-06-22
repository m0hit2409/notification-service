package com.example.notifications.channel;

import jakarta.validation.constraints.NotNull;

public record UpdateChannelConfigRequest(@NotNull Boolean enabled) {
}

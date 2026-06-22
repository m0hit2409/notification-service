package com.example.notifications.channel;

// Strategy: one implementation per channel - see DECISIONS.md
public interface ChannelSender {

    Channel channel();

    SendOutcome send(SendContext context);
}

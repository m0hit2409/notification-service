package com.example.notifications.channel;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

// Registry over the Strategy set - new ChannelSender beans are picked up automatically
@Component
public class ChannelSenderRegistry {

    private final Map<Channel, ChannelSender> byChannel;

    public ChannelSenderRegistry(List<ChannelSender> senders) {
        this.byChannel = senders.stream()
                .collect(Collectors.toMap(ChannelSender::channel, Function.identity()));
    }

    public ChannelSender resolve(Channel channel) {
        ChannelSender sender = byChannel.get(channel);
        if (sender == null) {
            throw new UnsupportedChannelException(channel);
        }
        return sender;
    }
}

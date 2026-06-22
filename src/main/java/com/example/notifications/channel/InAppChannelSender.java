package com.example.notifications.channel;

import org.springframework.stereotype.Component;

@Component
public class InAppChannelSender extends AbstractMockChannelSender {

    @Override
    public Channel channel() {
        return Channel.IN_APP;
    }
}

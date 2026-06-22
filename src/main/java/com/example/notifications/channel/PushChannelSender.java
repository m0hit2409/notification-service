package com.example.notifications.channel;

import org.springframework.stereotype.Component;

@Component
public class PushChannelSender extends AbstractMockChannelSender {

    @Override
    public Channel channel() {
        return Channel.PUSH;
    }
}

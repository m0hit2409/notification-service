package com.example.notifications.channel;

import org.springframework.stereotype.Component;

@Component
public class SmsChannelSender extends AbstractMockChannelSender {

    @Override
    public Channel channel() {
        return Channel.SMS;
    }
}

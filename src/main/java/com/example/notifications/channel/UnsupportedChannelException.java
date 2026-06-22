package com.example.notifications.channel;

public class UnsupportedChannelException extends RuntimeException {

    public UnsupportedChannelException(Channel channel) {
        super("No ChannelSender registered for channel: " + channel);
    }
}

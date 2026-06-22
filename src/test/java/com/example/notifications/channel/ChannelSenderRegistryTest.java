package com.example.notifications.channel;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChannelSenderRegistryTest {

    private static ChannelSender senderFor(Channel channel) {
        return new ChannelSender() {
            @Override
            public Channel channel() {
                return channel;
            }

            @Override
            public SendOutcome send(SendContext context) {
                return SendOutcome.ok();
            }
        };
    }

    @Test
    void resolvesTheSenderRegisteredForAChannel() {
        ChannelSender emailSender = senderFor(Channel.EMAIL);
        ChannelSenderRegistry registry = new ChannelSenderRegistry(List.of(emailSender, senderFor(Channel.SMS)));

        assertThat(registry.resolve(Channel.EMAIL)).isSameAs(emailSender);
    }

    @Test
    void throwsForAChannelWithNoRegisteredSender() {
        ChannelSenderRegistry registry = new ChannelSenderRegistry(List.of(senderFor(Channel.EMAIL)));

        assertThatThrownBy(() -> registry.resolve(Channel.PUSH))
                .isInstanceOf(UnsupportedChannelException.class);
    }
}

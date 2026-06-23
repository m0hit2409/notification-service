package com.example.notifications.channel;

import org.springframework.beans.factory.annotation.Value;

import java.util.concurrent.ThreadLocalRandom;

// Template Method: shared failure-injection skeleton: deterministic markers in the recipient
// take priority, then a configurable random rate simulates organic transient flakiness. The four
// concrete subclasses exist as per-channel integration seams - each is where a real provider SDK
// (SES, Twilio, FCM, ...) would replace this mock send(); ChannelSenderRegistry routes to them by
// channel(). Today they differ only by channel(), which is the point: the dispatch path is already
// channel-agnostic.
public abstract class AbstractMockChannelSender implements ChannelSender {

    @Value("${channel.mock.random-failure-rate:0.05}")
    private double randomFailureRate;

    @Override
    public final SendOutcome send(SendContext context) {
        String recipient = context.recipient().toLowerCase();
        if (recipient.contains(FailureMarkers.TRANSIENT)) {
            return SendOutcome.transientFailure("simulated transient failure (recipient marker)");
        }
        if (recipient.contains(FailureMarkers.PERMANENT)) {
            return SendOutcome.permanentFailure("simulated permanent failure (recipient marker)");
        }
        if (ThreadLocalRandom.current().nextDouble() < randomFailureRate) {
            return SendOutcome.transientFailure("simulated transient failure (random rate)");
        }
        return SendOutcome.ok();
    }
}

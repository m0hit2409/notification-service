package com.example.notifications.channel;

import org.springframework.beans.factory.annotation.Value;

import java.util.concurrent.ThreadLocalRandom;

// Template Method: shared failure-injection skeleton: deterministic markers in the recipient
// take priority, then a configurable random rate simulates organic transient flakiness.
public abstract class AbstractMockChannelSender implements ChannelSender {

    @Value("${channel.mock.random-failure-rate:0.05}")
    private double randomFailureRate;

    @Override
    public final SendOutcome send(SendContext context) {
        simulateLatency();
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

    // Hook: subclasses may override for a channel-flavored cosmetic delay; default is none
    protected void simulateLatency() {
    }
}

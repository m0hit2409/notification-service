package com.example.notifications.dispatch;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;

@Component
public class ExponentialBackoffWithJitter implements BackoffStrategy {

    @Value("${notification.backoff.base-seconds}")
    private long baseSeconds;

    @Value("${notification.backoff.factor}")
    private double factor;

    @Value("${notification.backoff.cap-seconds}")
    private long capSeconds;

    @Value("${notification.backoff.jitter-millis}")
    private long jitterMillis;

    @Override
    public Duration nextDelay(int attemptNumber) {
        double raw = baseSeconds * Math.pow(factor, Math.max(0, attemptNumber - 1));
        long cappedSeconds = Math.min((long) raw, capSeconds);
        long jitter = jitterMillis > 0 ? ThreadLocalRandom.current().nextLong(jitterMillis + 1) : 0;
        return Duration.ofSeconds(cappedSeconds).plusMillis(jitter);
    }
}

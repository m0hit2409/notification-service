package com.example.notifications.dispatch;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class ExponentialBackoffWithJitterTest {

    private final ExponentialBackoffWithJitter backoff = new ExponentialBackoffWithJitter();

    private void configure(long baseSeconds, double factor, long capSeconds, long jitterMillis) {
        ReflectionTestUtils.setField(backoff, "baseSeconds", baseSeconds);
        ReflectionTestUtils.setField(backoff, "factor", factor);
        ReflectionTestUtils.setField(backoff, "capSeconds", capSeconds);
        ReflectionTestUtils.setField(backoff, "jitterMillis", jitterMillis);
    }

    @Test
    void delayDoublesWithEachAttemptBeforeJitter() {
        configure(2, 2.0, 120, 0);

        assertThat(backoff.nextDelay(1)).isEqualTo(Duration.ofSeconds(2));
        assertThat(backoff.nextDelay(2)).isEqualTo(Duration.ofSeconds(4));
        assertThat(backoff.nextDelay(3)).isEqualTo(Duration.ofSeconds(8));
        assertThat(backoff.nextDelay(4)).isEqualTo(Duration.ofSeconds(16));
    }

    @Test
    void delayNeverExceedsTheConfiguredCap() {
        configure(2, 2.0, 10, 0);

        assertThat(backoff.nextDelay(10)).isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    void jitterAddsAtMostTheConfiguredBound() {
        configure(2, 2.0, 120, 500);

        for (int i = 0; i < 50; i++) {
            Duration delay = backoff.nextDelay(1);
            assertThat(delay).isBetween(Duration.ofSeconds(2), Duration.ofSeconds(2).plusMillis(500));
        }
    }
}

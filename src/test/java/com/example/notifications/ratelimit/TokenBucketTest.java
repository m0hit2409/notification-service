package com.example.notifications.ratelimit;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TokenBucketTest {

    @Test
    void allowsConsumptionUpToCapacityThenDenies() {
        TokenBucket bucket = new TokenBucket(3, 0);

        assertThat(bucket.tryConsume(1)).isTrue();
        assertThat(bucket.tryConsume(1)).isTrue();
        assertThat(bucket.tryConsume(1)).isTrue();
        assertThat(bucket.tryConsume(1)).isFalse();
    }

    @Test
    void refillsOverTimeUpToCapacity() throws InterruptedException {
        TokenBucket bucket = new TokenBucket(1, 10); // 10 tokens/sec refill
        assertThat(bucket.tryConsume(1)).isTrue();
        assertThat(bucket.tryConsume(1)).isFalse();

        Thread.sleep(150); // ~1.5 tokens worth of refill, capped at capacity=1

        assertThat(bucket.tryConsume(1)).isTrue();
    }
}

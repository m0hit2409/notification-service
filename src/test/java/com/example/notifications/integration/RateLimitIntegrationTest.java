package com.example.notifications.integration;

import com.example.notifications.support.IntegrationTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RateLimitIntegrationTest extends IntegrationTestSupport {

    @Test
    void tenantCannotConfigureALimitAboveThePlatformCeiling() throws Exception {
        var account = createTenantWithAdmin("ratelimit-ceiling");
        mockMvc.perform(put("/api/v1/tenants/" + account.tenantId() + "/limit-ceiling").with(asPlatformAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"channel\":\"EMAIL\",\"capacity\":20,\"refillPerSecond\":2.0}"))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/v1/rate-limits/EMAIL").with(account.auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"capacity\":50,\"refillPerSecond\":5.0}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(put("/api/v1/rate-limits/EMAIL").with(account.auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"capacity\":20,\"refillPerSecond\":2.0}"))
                .andExpect(status().isOk());
    }

    @Test
    void burstBeyondCapacityIsThrottledNotDroppedOrDuplicated() throws Exception {
        var account = createTenantWithAdmin("ratelimit-throttle");
        long templateId = createTemplate(account, "tpl", "EMAIL", "s", "b");

        // tight limit: 2 immediate, then refill at 2/sec
        mockMvc.perform(put("/api/v1/rate-limits/EMAIL").with(account.auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"capacity\":2,\"refillPerSecond\":2.0}"))
                .andExpect(status().isOk());

        for (int i = 0; i < 6; i++) {
            String body = objectMapper.writeValueAsString(Map.of("templateId", templateId,
                    "recipient", "throttle" + i + "@example.com"));
            mockMvc.perform(post("/api/v1/notifications").with(account.auth())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isCreated());
        }

        // not all 6 dispatch instantly - the limiter is doing something, not a no-op
        Thread.sleep(50);
        String afterBurst = mockMvc.perform(get("/api/v1/notifications?status=SENT&size=20").with(account.auth()))
                .andReturn().getResponse().getContentAsString();
        int sentImmediately = objectMapper.readTree(afterBurst).get("totalElements").asInt();
        assertThat(sentImmediately).isLessThan(6);

        // but every one of them eventually gets dispatched - throttled, not dropped
        await().atMost(Duration.ofSeconds(8)).untilAsserted(() -> {
            String response = mockMvc.perform(get("/api/v1/notifications?status=SENT&size=20").with(account.auth()))
                    .andReturn().getResponse().getContentAsString();
            assertThat(objectMapper.readTree(response).get("totalElements").asInt()).isEqualTo(6);
        });
    }
}

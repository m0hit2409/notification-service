package com.example.notifications.integration;

import com.example.notifications.support.IntegrationTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// A noisy tenant's large backlog must not starve a quiet tenant's single notification - the
// whole reason JobSelectionStrategy ranks fairly by tenant instead of strict FIFO.
class FairnessIntegrationTest extends IntegrationTestSupport {

    @Test
    void aSingleNotificationFromAQuietTenantIsNotStarvedByANoisyTenantsBacklog() throws Exception {
        var noisyTenant = createTenantWithAdmin("fairness-noisy");
        var quietTenant = createTenantWithAdmin("fairness-quiet");
        long noisyTemplateId = createTemplate(noisyTenant, "tpl", "EMAIL", "s", "b");
        long quietTemplateId = createTemplate(quietTenant, "tpl", "EMAIL", "s", "b");

        // test profile caps batch-size=10 and max-per-tenant-per-cycle=3, so a 30-row noisy
        // backlog spans three full poll cycles on its own - without the per-tenant cap, a
        // strict-FIFO selection (ORDER BY created_at LIMIT 10) would push the quiet tenant's
        // notification (created last, position 31) out of every one of those cycles.
        for (int i = 0; i < 30; i++) {
            sendTo(noisyTenant, noisyTemplateId, "noisy" + i + "@example.com");
        }
        long quietId = sendTo(quietTenant, quietTemplateId, "quiet@example.com");

        // the quiet tenant's lone notification is included in the very first cycle (capped at
        // 3 from the noisy tenant) and completes almost immediately - if fairness regressed to
        // strict FIFO, it would instead wait out three full cycles of the noisy backlog first.
        await().atMost(Duration.ofSeconds(3)).untilAsserted(() -> {
            String response = mockMvc.perform(get("/api/v1/notifications/" + quietId).with(quietTenant.auth()))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(objectMapper.readTree(response).get("status").asText()).isEqualTo("SENT");
        });
    }

    private long sendTo(TenantAdminAccount account, long templateId, String recipient) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of("templateId", templateId, "recipient", recipient));
        String response = mockMvc.perform(post("/api/v1/notifications").with(account.auth())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).get("id").asLong();
    }
}

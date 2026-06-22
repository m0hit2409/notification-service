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

class DeliveryReportIntegrationTest extends IntegrationTestSupport {

    @Test
    void summaryGroupsCountsByChannelAndStatus() throws Exception {
        var account = createTenantWithAdmin("report-summary");
        long emailTemplateId = createTemplate(account, "email-tpl", "EMAIL", "s", "b");
        long smsTemplateId = createTemplate(account, "sms-tpl", "SMS", null, "b");

        sendTo(account, emailTemplateId, "ok1@example.com");
        sendTo(account, emailTemplateId, "ok2@example.com");
        sendTo(account, emailTemplateId, "failpermanent@example.com");
        sendTo(account, smsTemplateId, "15550000001");

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            String response = mockMvc.perform(get("/api/v1/reports/summary").with(account.auth()))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            var summary = objectMapper.readTree(response).get("countsByChannelAndStatus");
            assertThat(summary.get("EMAIL").get("SENT").asInt()).isEqualTo(2);
            assertThat(summary.get("EMAIL").get("FAILED").asInt()).isEqualTo(1);
            assertThat(summary.get("SMS").get("SENT").asInt()).isEqualTo(1);
        });
    }

    @Test
    void summaryCanBeFilteredByChannel() throws Exception {
        var account = createTenantWithAdmin("report-filter");
        long emailTemplateId = createTemplate(account, "email-tpl", "EMAIL", "s", "b");
        long smsTemplateId = createTemplate(account, "sms-tpl", "SMS", null, "b");
        sendTo(account, emailTemplateId, "ok@example.com");
        sendTo(account, smsTemplateId, "15550000002");

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            String response = mockMvc.perform(get("/api/v1/reports/summary?channel=EMAIL").with(account.auth()))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            var summary = objectMapper.readTree(response).get("countsByChannelAndStatus");
            assertThat(summary.has("SMS")).isFalse();
            assertThat(summary.get("EMAIL").get("SENT").asInt()).isEqualTo(1);
        });
    }

    private void sendTo(TenantAdminAccount account, long templateId, String recipient) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of("templateId", templateId, "recipient", recipient));
        mockMvc.perform(post("/api/v1/notifications").with(account.auth())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
    }
}

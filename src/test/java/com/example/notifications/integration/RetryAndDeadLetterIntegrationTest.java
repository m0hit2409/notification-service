package com.example.notifications.integration;

import com.example.notifications.support.IntegrationTestSupport;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RetryAndDeadLetterIntegrationTest extends IntegrationTestSupport {

    @Test
    void permanentFailureGoesStraightToFailedWithNoRetry() throws Exception {
        var account = createTenantWithAdmin("retry-permanent");
        long templateId = createTemplate(account, "tpl", "EMAIL", "s", "b");

        long id = sendTo(account, templateId, "failpermanent@example.com");

        JsonNode detail = awaitStatus(account, id, "FAILED", Duration.ofSeconds(5));
        assertThat(detail.get("attemptCount").asInt()).isEqualTo(1);
        assertThat(detail.get("attempts")).hasSize(1);
        assertThat(detail.get("attempts").get(0).get("status").asText()).isEqualTo("PERMANENT_FAILURE");
    }

    @Test
    void transientFailureRetriesUntilExhaustedThenDeadLetters() throws Exception {
        var account = createTenantWithAdmin("retry-transient");
        long templateId = createTemplate(account, "tpl", "EMAIL", "s", "b");

        long id = sendTo(account, templateId, "failtransient@example.com");

        JsonNode detail = awaitStatus(account, id, "DEAD_LETTER", Duration.ofSeconds(10));
        assertThat(detail.get("attemptCount").asInt()).isEqualTo(detail.get("maxAttempts").asInt());
        assertThat(detail.get("attempts")).hasSize(detail.get("maxAttempts").asInt());
        detail.get("attempts").forEach(attempt ->
                assertThat(attempt.get("status").asText()).isEqualTo("TRANSIENT_FAILURE"));

        // every attempt and every status transition is in the audit trail, not just the outcome:
        // one claim event (-> IN_PROGRESS) plus one outcome event per attempt
        assertThat(detail.get("statusEvents")).hasSize(2 * detail.get("maxAttempts").asInt());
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

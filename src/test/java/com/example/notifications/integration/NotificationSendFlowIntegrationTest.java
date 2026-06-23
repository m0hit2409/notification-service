package com.example.notifications.integration;

import com.example.notifications.support.IntegrationTestSupport;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class NotificationSendFlowIntegrationTest extends IntegrationTestSupport {

    @Test
    void normalSendIsDispatchedAndMarkedSent() throws Exception {
        var account = createTenantWithAdmin("send-happy");
        long templateId = createTemplate(account, "order-confirmation", "EMAIL",
                "Order {{orderId}} confirmed", "Hi {{firstName}}, order {{orderId}} is on its way.");

        String body = objectMapper.writeValueAsString(Map.of("templateId", templateId,
                "recipient", "user@example.com", "variables", Map.of("firstName", "Asha", "orderId", "O1")));
        String response = mockMvc.perform(post("/api/v1/notifications").with(account.auth())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long id = objectMapper.readTree(response).get("id").asLong();

        JsonNode detail = awaitStatus(account, id, "SENT", Duration.ofSeconds(5));
        assertThat(detail.get("attempts")).hasSize(1);
        assertThat(detail.get("attempts").get(0).get("status").asText()).isEqualTo("SUCCESS");
        // claim (-> IN_PROGRESS) and outcome (-> SENT) are both audited, not just the outcome
        assertThat(detail.get("statusEvents")).hasSize(2);
        assertThat(detail.get("statusEvents").get(0).get("toStatus").asText()).isEqualTo("IN_PROGRESS");
        assertThat(detail.get("statusEvents").get(1).get("toStatus").asText()).isEqualTo("SENT");
    }

    @Test
    void missingVariableIsRejectedAtSendTime() throws Exception {
        var account = createTenantWithAdmin("send-missingvar");
        long templateId = createTemplate(account, "needs-vars", "EMAIL", "s {{orderId}}", "b {{firstName}}");

        String body = objectMapper.writeValueAsString(Map.of("templateId", templateId,
                "recipient", "user@example.com", "variables", Map.of("firstName", "Asha")));
        mockMvc.perform(post("/api/v1/notifications").with(account.auth())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("orderId")));
    }

    @Test
    void idempotencyKeyReplayReturnsTheSameNotification() throws Exception {
        var account = createTenantWithAdmin("send-idem");
        long templateId = createTemplate(account, "tpl", "EMAIL", "s", "b");
        String body = objectMapper.writeValueAsString(Map.of("templateId", templateId,
                "recipient", "user@example.com", "idempotencyKey", "fixed-key-1"));

        String first = mockMvc.perform(post("/api/v1/notifications").with(account.auth())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String second = mockMvc.perform(post("/api/v1/notifications").with(account.auth())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        long firstId = objectMapper.readTree(first).get("id").asLong();
        long secondId = objectMapper.readTree(second).get("id").asLong();
        assertThat(secondId).isEqualTo(firstId);
    }

    @Test
    void concurrentRequestsWithTheSameIdempotencyKeyStillProduceOnlyOneNotification() throws Exception {
        var account = createTenantWithAdmin("send-idem-race");
        long templateId = createTemplate(account, "tpl", "EMAIL", "s", "b");
        String body = objectMapper.writeValueAsString(Map.of("templateId", templateId,
                "recipient", "racer@example.com", "idempotencyKey", "race-key-1"));

        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Callable<Long>> tasks = IntStream.range(0, 8).<Callable<Long>>mapToObj(i -> () -> {
            String response = mockMvc.perform(post("/api/v1/notifications").with(account.auth())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isCreated())
                    .andReturn().getResponse().getContentAsString();
            return objectMapper.readTree(response).get("id").asLong();
        }).toList();

        List<Future<Long>> futures = pool.invokeAll(tasks);
        List<Long> ids = futures.stream().map(f -> {
            try {
                return f.get();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }).toList();
        pool.shutdown();

        assertThat(ids).allMatch(id -> id.equals(ids.get(0)));
    }

    @Test
    void bulkSendAcceptsValidRecipientsAndRejectsInvalidOnesInTheSameResponse() throws Exception {
        var account = createTenantWithAdmin("send-bulk");
        long templateId = createTemplate(account, "tpl", "EMAIL", "s {{orderId}}", "b {{firstName}}");

        String body = objectMapper.writeValueAsString(Map.of("templateId", templateId, "recipients", List.of(
                Map.of("recipient", "a@example.com", "variables", Map.of("firstName", "A", "orderId", "O1")),
                Map.of("recipient", "not-an-email", "variables", Map.of("firstName", "B", "orderId", "O2")),
                Map.of("recipient", "c@example.com", "variables", Map.of("firstName", "C"))
        )));

        mockMvc.perform(post("/api/v1/notifications/bulk").with(account.auth())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accepted", hasSize(1)))
                .andExpect(jsonPath("$.accepted[0].recipient").value("a@example.com"))
                .andExpect(jsonPath("$.rejected", hasSize(2)));
    }

    @Test
    void disabledChannelRejectsTheSendUpfront() throws Exception {
        var account = createTenantWithAdmin("send-disabled-channel");
        long templateId = createTemplate(account, "tpl", "EMAIL", "s", "b");
        mockMvc.perform(put("/api/v1/channels/EMAIL").with(account.auth())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(status().isOk());

        String body = objectMapper.writeValueAsString(Map.of("templateId", templateId, "recipient", "user@example.com"));
        mockMvc.perform(post("/api/v1/notifications").with(account.auth())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
    }

    @Test
    void scheduledSendStaysPendingThenFiresOnceItsTimeArrives() throws Exception {
        var account = createTenantWithAdmin("send-scheduled");
        long templateId = createTemplate(account, "tpl", "EMAIL", "s", "b");
        String scheduledAt = Instant.now().plusSeconds(1).toString();
        String body = objectMapper.writeValueAsString(Map.of("templateId", templateId,
                "recipient", "user@example.com", "scheduledAt", scheduledAt));

        String response = mockMvc.perform(post("/api/v1/notifications").with(account.auth())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        long id = objectMapper.readTree(response).get("id").asLong();

        mockMvc.perform(get("/api/v1/notifications/" + id).with(account.auth()))
                .andExpect(jsonPath("$.status").value("PENDING"));

        awaitStatus(account, id, "SENT", Duration.ofSeconds(8));
    }

    @Test
    void cancellingABeforeDispatchPreventsItFromEverSending() throws Exception {
        var account = createTenantWithAdmin("send-cancel");
        long templateId = createTemplate(account, "tpl", "EMAIL", "s", "b");
        String body = objectMapper.writeValueAsString(Map.of("templateId", templateId,
                "recipient", "user@example.com", "scheduledAt", "2099-01-01T00:00:00Z"));
        String response = mockMvc.perform(post("/api/v1/notifications").with(account.auth())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long id = objectMapper.readTree(response).get("id").asLong();

        mockMvc.perform(post("/api/v1/notifications/" + id + "/cancel").with(account.auth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        // cancelling something already terminal is rejected, not silently re-applied
        mockMvc.perform(post("/api/v1/notifications/" + id + "/cancel").with(account.auth()))
                .andExpect(status().isConflict());

        mockMvc.perform(get("/api/v1/notifications/" + id).with(account.auth()))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.attemptCount").value(0));
    }
}

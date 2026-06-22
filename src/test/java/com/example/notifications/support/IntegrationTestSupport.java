package com.example.notifications.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Each test creates its own tenant/admin via the real API rather than relying on shared seed
// data or transactional rollback - the dispatch engine runs on background threads that need to
// see committed data, so per-test transaction rollback isn't an option here.
@ExtendWith(SpringExtension.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class IntegrationTestSupport {

    protected static final String PLATFORM_ADMIN_USER = "platformadmin";
    protected static final String PLATFORM_ADMIN_PASS = "platformadmin123";

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected ObjectMapper objectMapper;

    public record TenantAdminAccount(Long tenantId, String username, String password) {

        public RequestPostProcessor auth() {
            return httpBasic(username, password);
        }
    }

    protected RequestPostProcessor asPlatformAdmin() {
        return httpBasic(PLATFORM_ADMIN_USER, PLATFORM_ADMIN_PASS);
    }

    protected long createTenant(String prefix) throws Exception {
        String name = prefix + "-" + UUID.randomUUID();
        String body = objectMapper.writeValueAsString(Map.of("name", name));
        String response = mockMvc.perform(post("/api/v1/tenants").with(asPlatformAdmin())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).get("id").asLong();
    }

    protected TenantAdminAccount createTenantWithAdmin(String prefix) throws Exception {
        long tenantId = createTenant(prefix);
        String username = prefix + "-admin-" + UUID.randomUUID();
        String password = "password123";
        String body = objectMapper.writeValueAsString(Map.of("username", username, "password", password));
        mockMvc.perform(post("/api/v1/tenants/" + tenantId + "/admins").with(asPlatformAdmin())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
        return new TenantAdminAccount(tenantId, username, password);
    }

    protected long createTemplate(TenantAdminAccount account, String name, String channel, String subject, String body) throws Exception {
        Map<String, Object> request = subject == null
                ? Map.of("name", name, "channel", channel, "body", body)
                : Map.of("name", name, "channel", channel, "subject", subject, "body", body);
        String response = mockMvc.perform(post("/api/v1/templates").with(account.auth())
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).get("id").asLong();
    }

    // Polls GET /notifications/{id} until status matches, instead of sleeping a fixed duration -
    // the background poller's timing is approximate, so a fixed sleep would be flaky either way.
    protected JsonNode awaitStatus(TenantAdminAccount account, long notificationId, String expectedStatus, Duration timeout) {
        AtomicReference<JsonNode> last = new AtomicReference<>();
        await().atMost(timeout).pollInterval(Duration.ofMillis(150)).untilAsserted(() -> {
            String response = mockMvc.perform(get("/api/v1/notifications/" + notificationId).with(account.auth()))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            JsonNode node = objectMapper.readTree(response);
            last.set(node);
            assertThat(node.get("status").asText()).isEqualTo(expectedStatus);
        });
        return last.get();
    }
}

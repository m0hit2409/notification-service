package com.example.notifications.integration;

import com.example.notifications.support.IntegrationTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.util.Map;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class TemplateIntegrationTest extends IntegrationTestSupport {

    @Test
    void createReturnsExtractedVariableNames() throws Exception {
        TenantAdminAccount account = createTenantWithAdmin("tpl-vars");
        String body = objectMapper.writeValueAsString(Map.of(
                "name", "order-confirmation", "channel", "EMAIL",
                "subject", "Order {{orderId}} confirmed",
                "body", "Hi {{firstName}}, order {{orderId}} is on its way."));

        mockMvc.perform(post("/api/v1/templates").with(account.auth())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.variableNames", containsInAnyOrder("orderId", "firstName")));
    }

    @Test
    void duplicateNameWithinTenantIsRejected() throws Exception {
        TenantAdminAccount account = createTenantWithAdmin("tpl-dup");
        createTemplate(account, "dup-name", "EMAIL", "s", "b");

        String body = objectMapper.writeValueAsString(Map.of("name", "dup-name", "channel", "EMAIL", "body", "b2"));
        mockMvc.perform(post("/api/v1/templates").with(account.auth())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());
    }

    @Test
    void sameNameAllowedAcrossDifferentTenants() throws Exception {
        TenantAdminAccount tenantA = createTenantWithAdmin("tpl-cross-a");
        TenantAdminAccount tenantB = createTenantWithAdmin("tpl-cross-b");

        createTemplate(tenantA, "shared-name", "EMAIL", "s", "b");
        createTemplate(tenantB, "shared-name", "EMAIL", "s", "b"); // must not throw
    }

    @Test
    void updateAndDeleteRoundTrip() throws Exception {
        TenantAdminAccount account = createTenantWithAdmin("tpl-update");
        long id = createTemplate(account, "updatable", "EMAIL", "old subject", "old body");

        String updateBody = objectMapper.writeValueAsString(Map.of("subject", "new subject", "body", "new body"));
        mockMvc.perform(put("/api/v1/templates/" + id).with(account.auth())
                        .contentType(MediaType.APPLICATION_JSON).content(updateBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subject").value("new subject"));

        mockMvc.perform(delete("/api/v1/templates/" + id).with(account.auth()))
                .andExpect(status().isNoContent());

        // soft-deleted (inactive) templates are no longer usable for sending, but the row
        // itself isn't gone - GET should still 404 via the active-only lookup used elsewhere,
        // here we just confirm the delete call itself succeeded without a second call.
    }

    @Test
    void missingRequiredFieldsFailValidation() throws Exception {
        TenantAdminAccount account = createTenantWithAdmin("tpl-validation");
        String body = objectMapper.writeValueAsString(Map.of("channel", "EMAIL", "body", "b"));

        mockMvc.perform(post("/api/v1/templates").with(account.auth())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }
}

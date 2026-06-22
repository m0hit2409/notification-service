package com.example.notifications.integration;

import com.example.notifications.support.IntegrationTestSupport;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuthAndRbacIntegrationTest extends IntegrationTestSupport {

    @Test
    void unauthenticatedRequestsAreRejected() throws Exception {
        mockMvc.perform(get("/api/v1/tenants"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tenantAdminCannotAccessPlatformAdminEndpoints() throws Exception {
        TenantAdminAccount account = createTenantWithAdmin("rbac-tenant");

        mockMvc.perform(get("/api/v1/tenants").with(account.auth()))
                .andExpect(status().isForbidden());
    }

    @Test
    void platformAdminCannotAccessTenantAdminEndpoints() throws Exception {
        mockMvc.perform(get("/api/v1/templates").with(asPlatformAdmin()))
                .andExpect(status().isForbidden());
    }

    @Test
    void tenantAdminCannotReadAnotherTenantsTemplate() throws Exception {
        TenantAdminAccount tenantA = createTenantWithAdmin("rbac-a");
        TenantAdminAccount tenantB = createTenantWithAdmin("rbac-b");
        long templateId = createTemplate(tenantA, "isolated-template", "EMAIL", "subj", "body");

        mockMvc.perform(get("/api/v1/templates/" + templateId).with(tenantB.auth()))
                .andExpect(status().isNotFound());

        // the owning tenant can still read it - confirms the 404 above is isolation, not a bug
        mockMvc.perform(get("/api/v1/templates/" + templateId).with(tenantA.auth()))
                .andExpect(status().isOk());
    }

    @Test
    void wrongPasswordIsRejected() throws Exception {
        TenantAdminAccount account = createTenantWithAdmin("rbac-badpass");

        mockMvc.perform(post("/api/v1/templates").with(httpBasicWrongPassword(account))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor httpBasicWrongPassword(TenantAdminAccount account) {
        return org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                .httpBasic(account.username(), "definitely-wrong");
    }
}

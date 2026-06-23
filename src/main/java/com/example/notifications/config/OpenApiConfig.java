package com.example.notifications.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    private static final String BASIC_AUTH_SCHEME = "basicAuth";

    // The API has no public endpoints, so every "Try it out" call in Swagger UI needs
    // credentials - this registers HTTP Basic globally and surfaces the "Authorize" button
    // rather than requiring per-endpoint @SecurityRequirement annotations.
    @Bean
    public OpenAPI notificationServiceOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Notification Service API")
                        .version("v1")
                        .description("Multi-tenant notification service: templates, channel-scoped "
                                + "sends, rate limits, retries, and delivery tracking. All endpoints "
                                + "require HTTP Basic auth - use Authorize below with a platform admin "
                                + "or tenant admin account (see README for seeded credentials)."))
                .addSecurityItem(new SecurityRequirement().addList(BASIC_AUTH_SCHEME))
                .components(new Components().addSecuritySchemes(BASIC_AUTH_SCHEME,
                        new SecurityScheme()
                                .name(BASIC_AUTH_SCHEME)
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("basic")));
    }
}

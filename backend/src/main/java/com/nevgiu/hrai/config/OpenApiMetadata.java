package com.nevgiu.hrai.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "springdoc.api-docs.enabled", havingValue = "true")
class OpenApiMetadata {
    @Bean
    OpenAPI hrAiOpenApi() {
        return new OpenAPI().info(new Info()
                .title("HR AI Recruitment API")
                .version("1.0.0")
                .description("Session-based API. Mutations require CSRF protection. Feature-gated operations "
                        + "such as transcription are available only when enabled in the target environment."))
                .servers(List.of(new Server().url("/").description("Choose the base URL of your target environment.")));
    }
}

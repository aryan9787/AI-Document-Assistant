package com.docassistant.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI docAssistantOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("AI Document Assistant API")
                        .version("1.0.0")
                        .description("Upload PDFs, ingest chunks asynchronously via PostgreSQL job queue, and ask questions with page-level citations."));
    }
}

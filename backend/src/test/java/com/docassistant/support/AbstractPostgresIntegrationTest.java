package com.docassistant.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.TimeZone;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class AbstractPostgresIntegrationTest {

    private static final DockerImageName PGVECTOR_IMAGE =
            DockerImageName.parse("pgvector/pgvector:pg16")
                    .asCompatibleSubstituteFor("postgres");

    private static final String EXTERNAL_DB_URL = System.getenv("TEST_DB_URL");
    private static final String EXTERNAL_DB_USER = System.getenv().getOrDefault("TEST_DB_USER", "test");
    private static final String EXTERNAL_DB_PASS = System.getenv().getOrDefault("TEST_DB_PASS", "test");

    protected static final PostgreSQLContainer<?> POSTGRES;

    static {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        if (EXTERNAL_DB_URL == null || EXTERNAL_DB_URL.isBlank()) {
            POSTGRES = new PostgreSQLContainer<>(PGVECTOR_IMAGE)
                    .withDatabaseName("docassistant_test")
                    .withUsername("test")
                    .withPassword("test");
            POSTGRES.start();
            Runtime.getRuntime().addShutdownHook(new Thread(POSTGRES::stop));
        } else {
            POSTGRES = null;
        }
    }

    @DynamicPropertySource
    static void registerDataSourceProperties(DynamicPropertyRegistry registry) {
        if (POSTGRES != null) {
            registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
            registry.add("spring.datasource.username", POSTGRES::getUsername);
            registry.add("spring.datasource.password", POSTGRES::getPassword);
        } else {
            registry.add("spring.datasource.url", () -> EXTERNAL_DB_URL);
            registry.add("spring.datasource.username", () -> EXTERNAL_DB_USER);
            registry.add("spring.datasource.password", () -> EXTERNAL_DB_PASS);
        }
        registry.add("app.ai.provider", () -> "mock");
        registry.add("app.ai.bedrock-enabled", () -> "false");
        registry.add("app.queue.enabled", () -> "false");
    }
}

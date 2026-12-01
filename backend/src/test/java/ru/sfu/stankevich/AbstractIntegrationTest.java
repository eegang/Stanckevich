package ru.sfu.stankevich;

import java.nio.file.Path;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

@SpringBootTest
@AutoConfigureMockMvc
public abstract class AbstractIntegrationTest {

    @TempDir static Path tempUploadDir;

    private static final String EXTERNAL_DB_URL = System.getProperty("test.db.url");
    private static PostgreSQLContainer<?> postgres;

    static {
        if (EXTERNAL_DB_URL == null || EXTERNAL_DB_URL.isBlank()) {
            postgres =
                    new PostgreSQLContainer<>("postgres:16-alpine")
                            .withDatabaseName("stankevich_test")
                            .withUsername("stankevich")
                            .withPassword("stankevich");
            postgres.start();
        }
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        if (EXTERNAL_DB_URL != null && !EXTERNAL_DB_URL.isBlank()) {
            registry.add("spring.datasource.url", () -> EXTERNAL_DB_URL);
            registry.add(
                    "spring.datasource.username",
                    () -> System.getProperty("test.db.user", "sasha"));
            registry.add(
                    "spring.datasource.password", () -> System.getProperty("test.db.password", ""));
            registry.add("spring.flyway.clean-disabled", () -> "false");
        } else {
            registry.add("spring.datasource.url", postgres::getJdbcUrl);
            registry.add("spring.datasource.username", postgres::getUsername);
            registry.add("spring.datasource.password", postgres::getPassword);
        }
        registry.add("app.storage.upload-dir", () -> tempUploadDir.toAbsolutePath().toString());
    }

    @BeforeAll
    static void resetDatabase(@Autowired Flyway flyway) {
        if (EXTERNAL_DB_URL != null && !EXTERNAL_DB_URL.isBlank()) {
            flyway.clean();
            flyway.migrate();
        }
    }
}

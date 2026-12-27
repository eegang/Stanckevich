package ru.sfu.stankevich;

import java.nio.file.Path;
import java.util.Locale;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import ru.sfu.stankevich.config.DevSeedRunner;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class AbstractIntegrationTest {

    private static final String TEST_JWT_KEY =
            "stankevich-it-hs256-key-9f4c2a8b7e1d6035a2b4c6d8e0f12345";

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
            assertSafeTestDatabaseUrl(EXTERNAL_DB_URL);
            registry.add("spring.datasource.url", () -> EXTERNAL_DB_URL);
            registry.add(
                    "spring.datasource.username",
                    () -> System.getProperty("test.db.user", "stankevich"));
            registry.add(
                    "spring.datasource.password", () -> System.getProperty("test.db.password", ""));
            registry.add("spring.flyway.clean-disabled", () -> "false");
        } else {
            registry.add("spring.datasource.url", postgres::getJdbcUrl);
            registry.add("spring.datasource.username", postgres::getUsername);
            registry.add("spring.datasource.password", postgres::getPassword);
        }
        registry.add("app.jwt.secret", () -> TEST_JWT_KEY);
        registry.add("app.jwt.cookie-secure", () -> "false");
        registry.add("app.csrf.enabled", () -> "true");
        registry.add("app.rate-limit.enabled", () -> "false");
        registry.add("app.webhook.block-private-ips", () -> "false");
        registry.add("springdoc.api-docs.enabled", () -> "true");
        registry.add("app.storage.upload-dir", () -> tempUploadDir.toAbsolutePath().toString());
    }

    @BeforeAll
    static void resetDatabase(
            @Autowired Flyway flyway, @Autowired(required = false) DevSeedRunner devSeedRunner)
            throws Exception {
        if (EXTERNAL_DB_URL != null && !EXTERNAL_DB_URL.isBlank()) {
            assertSafeTestDatabaseUrl(EXTERNAL_DB_URL);
            flyway.clean();
            flyway.migrate();
            if (devSeedRunner != null) {
                devSeedRunner.run(null);
            }
        }
    }

    private static void assertSafeTestDatabaseUrl(String jdbcUrl) {
        int lastSlash = jdbcUrl.lastIndexOf('/');
        String dbPart = lastSlash >= 0 ? jdbcUrl.substring(lastSlash + 1) : jdbcUrl;
        int queryIdx = dbPart.indexOf('?');
        String dbName = queryIdx >= 0 ? dbPart.substring(0, queryIdx) : dbPart;
        if (!dbName.toLowerCase(Locale.ROOT).contains("test")) {
            throw new IllegalStateException(
                    "Refusing to run flyway.clean() against non-test database: " + dbName);
        }
    }
}

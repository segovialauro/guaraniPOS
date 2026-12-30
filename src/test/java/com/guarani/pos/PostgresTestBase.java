package com.guarani.pos;

import java.sql.DriverManager;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.annotation.DirtiesContext;

@SpringBootTest
@DirtiesContext
@EnabledIfEnvironmentVariable(named = "POS_TEST_PG_PASSWORD", matches = ".+")
abstract class PostgresTestBase {
    private static final String URL = "jdbc:postgresql://localhost:5432/postgres";
    private static final String PASSWORD = System.getenv("POS_TEST_PG_PASSWORD");
    protected static final String SCHEMA = "pos_test_" + UUID.randomUUID().toString().replace("-", "");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("dnit.enabled", () -> "false");
        properties.add("spring.datasource.url", () -> URL + "?currentSchema=" + SCHEMA);
        properties.add("spring.datasource.username", () -> "postgres");
        properties.add("spring.datasource.password", () -> PASSWORD);
        properties.add("spring.flyway.schemas", () -> SCHEMA);
        properties.add("spring.flyway.default-schema", () -> SCHEMA);
    }

    @AfterAll
    static void cleanup() throws Exception {
        try (var connection = DriverManager.getConnection(URL, "postgres", PASSWORD);
             var statement = connection.createStatement()) {
            statement.execute("drop schema if exists " + SCHEMA + " cascade");
        }
    }


}

package com.guarani.pos.config;

import static org.assertj.core.api.Assertions.*;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

@EnabledIfEnvironmentVariable(named = "POS_TEST_PG_PASSWORD", matches = ".+")
class ProductionAdminConfigTest {
    @Test
    void replacesSeedOnceAndRejectsMissingPassword() {
        String schema = "pos_admin_" + UUID.randomUUID().toString().replace("-", "");
        var flyway = Flyway.configure().schemas(schema).dataSource(
                "jdbc:postgresql://localhost:5432/postgres?currentSchema=" + schema,
                "postgres", System.getenv("POS_TEST_PG_PASSWORD")).load();
        var db = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        var config = new ProductionAdminConfig();
        try {
            assertThatThrownBy(() -> config.migrateAndSecureAdmin("").migrate(flyway))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("APP_INITIAL_ADMIN_PASSWORD");
            String password = UUID.randomUUID().toString();
            config.migrateAndSecureAdmin(password).migrate(flyway);
            config.migrateAndSecureAdmin("").migrate(flyway);
            config.migrateAndSecureAdmin(UUID.randomUUID().toString()).migrate(flyway);
            String hash = db.queryForObject("select password_hash from usuario where id=1", String.class);
            assertThat(new BCryptPasswordEncoder().matches(password, hash)).isTrue();
        } finally {
            db.execute("drop schema if exists " + schema + " cascade");
        }
    }
}

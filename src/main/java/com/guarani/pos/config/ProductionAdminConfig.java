package com.guarani.pos.config;

import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

@Configuration
@Profile("prod")
public class ProductionAdminConfig {
    // Match only the original V2 seed; never reset an existing customer's password.
    private static final String SEED = "$2a$10$n5EQTro.2d/o9ghuAAJCAe09hGhCe7ZQPgFBt1.Isjq3DrWAYYK8C";
    private static final String MATCH = " where id=1 and empresa_id=1 and password_hash=?";

    @Bean
    FlywayMigrationStrategy migrateAndSecureAdmin(@Value("${APP_INITIAL_ADMIN_PASSWORD:}") String password) {
        return flyway -> {
            flyway.migrate();
            secureAdmin(new JdbcTemplate(flyway.getConfiguration().getDataSource()), password);
        };
    }

    static void secureAdmin(JdbcTemplate db, String password) {
        if (!Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from usuario" + MATCH + ")",
                Boolean.class, SEED))) {
            return;
        }
        if (password.length() < 16 || !password.equals(password.strip())
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalStateException("Set APP_INITIAL_ADMIN_PASSWORD (16+ characters, max 72 UTF-8 bytes)");
        }
        String encoded = new BCryptPasswordEncoder().encode(password);
        if (db.update("update usuario set password_hash=?" + MATCH, encoded, SEED) != 1) {
            throw new IllegalStateException("Could not initialize administrator");
        }
    }
}

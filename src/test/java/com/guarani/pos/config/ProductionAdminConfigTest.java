package com.guarani.pos.config;

import com.guarani.pos.auth.service.QuickPinProtector;
import com.guarani.pos.migration.V6__secure_user_access;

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
        var configuration = Flyway.configure().schemas(schema)
                .javaMigrations(new V6__secure_user_access(new QuickPinProtector(UUID.randomUUID().toString())))
                .dataSource(
                "jdbc:postgresql://localhost:5432/postgres?currentSchema=" + schema,
                "postgres", System.getenv("POS_TEST_PG_PASSWORD"));
        var flyway = configuration.target("8").load();
        var db = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        var config = new ProductionAdminConfig();
        try {
            assertThatThrownBy(() -> config.migrateAndSecureAdmin("").migrate(flyway))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("APP_INITIAL_ADMIN_PASSWORD");
            String password = UUID.randomUUID().toString();
            config.migrateAndSecureAdmin(password).migrate(flyway);
            db.update("""
                    insert into usuario(empresa_id, cedula, nombre_completo, password_hash, rol_codigo, estado)
                    values (1, '2000002', 'Segundo', 'test', 'ADMIN_EMPRESA', 'ACTIVO')
                    """);
            var upgraded = configuration.target("latest").load();
            config.migrateAndSecureAdmin("").migrate(upgraded);
            config.migrateAndSecureAdmin(UUID.randomUUID().toString()).migrate(upgraded);
            assertThat(db.queryForObject("select rol_codigo from usuario where id=1", String.class))
                    .isEqualTo("SUPER_ADMIN");
            assertThat(db.queryForObject("select rol_codigo from usuario where cedula='2000002'", String.class))
                    .isEqualTo("ADMIN_EMPRESA");
            assertThatThrownBy(() -> db.update("update usuario set rol_codigo='SUPER_ADMIN' where cedula='2000002'"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            String hash = db.queryForObject("select password_hash from usuario where id=1", String.class);
            assertThat(new BCryptPasswordEncoder().matches(password, hash)).isTrue();
        } finally {
            db.execute("drop schema if exists " + schema + " cascade");
        }
    }
}

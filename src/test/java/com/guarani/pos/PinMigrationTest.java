package com.guarani.pos;

import com.guarani.pos.auth.service.QuickPinProtector;
import com.guarani.pos.migration.V6__secure_user_access;
import java.sql.DriverManager;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "POS_TEST_PG_PASSWORD", matches = ".+")
class PinMigrationTest {
    @Test
    void upgradesExistingUsersOnce() throws Exception {
        String schema = "pos_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        String url = "jdbc:postgresql://localhost:5432/postgres?currentSchema=" + schema;
        String password = System.getenv("POS_TEST_PG_PASSWORD");
        var protector = new QuickPinProtector(UUID.randomUUID().toString());
        try (var connection = DriverManager.getConnection(url, "postgres", password);
             var sql = connection.createStatement()) {
            try {
                var config = Flyway.configure().schemas(schema).dataSource(url, "postgres", password);
                config.target("5").load().migrate();
                sql.execute("insert into usuario(empresa_id,cedula,nombre_completo,password_hash,quick_pin,rol_codigo,estado) values(1,'222','Test','unused','0123','CAJERO','ACTIVO')");
                var upgrade = Flyway.configure().schemas(schema).dataSource(url, "postgres", password)
                        .target("6").javaMigrations(new V6__secure_user_access(protector)).load();
                assertThat(upgrade.migrate().migrationsExecuted).isEqualTo(1);
                assertThat(upgrade.migrate().migrationsExecuted).isZero();
                try (var rows = sql.executeQuery("select quick_pin from usuario order by id")) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getString(1)).isNull();
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getString(1)).isEqualTo(protector.protect(1L, "0123"));
                }
            } finally {
                sql.execute("drop schema if exists " + schema + " cascade");
            }
        }
    }
}

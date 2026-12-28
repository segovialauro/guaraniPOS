package com.guarani.pos.migration;

import com.guarani.pos.auth.service.QuickPinProtector;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.stereotype.Component;

@Component
public class V6__secure_user_access extends BaseJavaMigration {
    private final QuickPinProtector protector;

    public V6__secure_user_access(QuickPinProtector protector) {
        this.protector = protector;
    }

    @Override
    public void migrate(Context context) throws Exception {
        var db = context.getConnection();
        try (var sql = db.createStatement()) {
            sql.execute("alter table usuario add column session_version bigint not null default 0");
            sql.execute("alter table usuario alter column quick_pin type varchar(64)");
            sql.execute("update usuario set quick_pin = null where rol_codigo not in ('CAJERO','SUPERVISOR')");
            try (var rows = sql.executeQuery("select id, empresa_id, quick_pin from usuario where quick_pin is not null");
                 var update = db.prepareStatement("update usuario set quick_pin = ? where id = ?")) {
                while (rows.next()) {
                    update.setString(1, protector.protect(rows.getLong("empresa_id"), rows.getString("quick_pin")));
                    update.setLong(2, rows.getLong("id"));
                    update.addBatch();
                }
                update.executeBatch();
            }
            sql.execute("alter table usuario add constraint ck_usuario_pin check (quick_pin is null or (rol_codigo in ('CAJERO','SUPERVISOR') and quick_pin ~ '^[a-f0-9]{64}$'))");
        }
    }
}

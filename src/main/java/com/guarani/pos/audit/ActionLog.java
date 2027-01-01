package com.guarani.pos.audit;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ActionLog {
    private final JdbcTemplate db;

    public ActionLog(JdbcTemplate db) {
        this.db = db;
    }

    // Never commit an audit entry separately from the business operation.
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(long company, long user, String action, String reference,
                       String before, String after, String reason) {
        int written = db.update("""
                insert into auditoria_accion (empresa_id, usuario_id, nombre, rol, accion, referencia,
                                              anterior, posterior, motivo)
                select empresa_id, id, nombre_completo, rol_codigo, ?, ?, ?, ?, ?
                from usuario where empresa_id = ? and id = ?
                """, action, reference, before, after, reason, company, user);
        if (written != 1) throw new IllegalStateException("No se pudo identificar al responsable de la operación.");
    }
}

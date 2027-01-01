package com.guarani.pos.audit;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ActionLog {
    private final JdbcTemplate db;

    private final AdminAlerts alerts;

    public ActionLog(JdbcTemplate db, AdminAlerts alerts) {
        this.db = db;
        this.alerts = alerts;
    }

    // Never commit an audit entry separately from the business operation.
    @Transactional(propagation = Propagation.MANDATORY)
    public long record(long company, long user, String action, String reference,
                       String before, String after, String reason) {
        var ids = db.queryForList("""
                insert into auditoria_accion (empresa_id, usuario_id, nombre, rol, accion, referencia,
                                              anterior, posterior, motivo)
                select empresa_id, id, nombre_completo, rol_codigo, ?, ?, ?, ?, ?
                from usuario where empresa_id = ? and id = ? returning id
                """, Long.class, action, reference, before, after, reason, company, user);
        if (ids.isEmpty()) throw new IllegalStateException("No se pudo identificar al responsable de la operación.");
        return ids.get(0);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void check(long company, long user, long id, AdminAlerts.Rule rule,
                      java.math.BigDecimal delta, java.math.BigDecimal base) {
        alerts.evaluate(company,user,id,rule,delta,base);
    }
}

package com.guarani.pos.audit;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class AdminAlerts {
    public enum Rule { DESCUENTO, ANULACIONES, DIFERENCIA, RETIRO, PRECIO }
    public record Limits(@Min(1) @Max(100) int discount, @Min(1) @Max(1000) int cancellations,
                         @Min(1) @Max(9999999999999L) long difference, @Min(1) @Max(9999999999999L) long withdrawal,
                         @Min(1) @Max(1000) int price) {}
    public record Alert(long id, Rule type, BigDecimal value, long threshold, OffsetDateTime date,
                        String actor, long userId, String reference, String before, String after,
                        String reason, OffsetDateTime reviewedAt, String reviewer) {}
    private static final Limits DEFAULTS = new Limits(20,3,50000,500000,25);
    private final JdbcTemplate db;

    public AdminAlerts(JdbcTemplate db) { this.db = db; }

    public Limits limits(long company) {
        return db.query("select * from alerta_config where empresa_id=?", (r,n) ->
                new Limits(r.getInt("descuento"), r.getInt("anulaciones"), r.getLong("diferencia"),
                        r.getLong("retiro"), r.getInt("precio")),company).stream().findFirst().orElse(DEFAULTS);
    }

    public void save(long company, Limits settings) {
        db.update("""
                insert into alerta_config (empresa_id,descuento,anulaciones,diferencia,retiro,precio)
                values (?,?,?,?,?,?) on conflict (empresa_id) do update set
                descuento=excluded.descuento, anulaciones=excluded.anulaciones, diferencia=excluded.diferencia,
                retiro=excluded.retiro, precio=excluded.precio
                """,company,settings.discount(),settings.cancellations(),settings.difference(),settings.withdrawal(),settings.price());
    }

    // Called in the original action's transaction. Compare before rounding percentages.
    void evaluate(long company, long user, long id, Rule rule, BigDecimal delta, BigDecimal base) {
        if (rule == Rule.ANULACIONES) {
            delta = db.queryForObject("""
                    select count(*) from auditoria_accion where empresa_id=? and usuario_id=?
                    and accion='Venta anulada' and fecha >= clock_timestamp() - interval '24 hours'
                    """,BigDecimal.class,company,user);
        }
        if (delta.signum() == 0 || (base != null && base.signum() <= 0)) return;
        Limits limits = limits(company);
        long threshold = switch(rule) {
            case DESCUENTO -> limits.discount();
            case ANULACIONES -> limits.cancellations();
            case DIFERENCIA -> limits.difference();
            case RETIRO -> limits.withdrawal();
            case PRECIO -> limits.price();
        };
        BigDecimal numerator = base == null ? delta : delta.movePointRight(2);
        BigDecimal divisor = base == null ? BigDecimal.ONE : base;
        if (numerator.abs().compareTo(divisor.multiply(BigDecimal.valueOf(threshold))) < 0) return;
        db.update("""
                insert into alerta_admin (empresa_id,accion_id,tipo,valor,umbral) values (?,?,?,?,?)
                """,company,id,rule.name(),numerator.divide(divisor,2,RoundingMode.HALF_UP),threshold);
    }

    public int pending(long company) {
        return db.queryForObject("select count(*) from alerta_admin where empresa_id=? and revisada is null",
                Integer.class,company);
    }

    public List<Alert> list(long company, boolean reviewed, long before) {
        return db.query("""
                select a.*, h.fecha,h.nombre,h.usuario_id,h.referencia,h.anterior,h.posterior,h.motivo
                from alerta_admin a join auditoria_accion h on a.accion_id=h.id and a.empresa_id=h.empresa_id
                where a.empresa_id=? and (a.revisada is not null)=? and a.accion_id<?
                order by a.accion_id desc limit 31
                """,(r,n) -> new Alert(r.getLong("accion_id"),Rule.valueOf(r.getString("tipo")),r.getBigDecimal("valor"),
                r.getLong("umbral"),r.getObject("fecha",OffsetDateTime.class),r.getString("nombre"),r.getLong("usuario_id"),
                r.getString("referencia"),r.getString("anterior"),r.getString("posterior"),r.getString("motivo"),
                r.getObject("revisada",OffsetDateTime.class),r.getString("responsable")),company,reviewed,before);
    }

    public void review(long company,long user,long id) {
        if (db.update("""
                update alerta_admin a set revisada=clock_timestamp(), responsable=u.nombre_completo || ' (#' || u.id || ')'
                from usuario u where u.empresa_id=a.empresa_id and u.id=? and a.empresa_id=?
                and a.accion_id=? and revisada is null
                """,user,company,id)!=1) throw new IllegalArgumentException("La alerta ya no está pendiente.");
    }
}

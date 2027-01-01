package com.guarani.pos.audit;

import com.guarani.pos.security.SecurityUtils;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auditoria")
public class ActionController {
    private static final ZoneId ZONE = ZoneId.of("America/Asuncion");
    private static final int SIZE = 30;
    private final NamedParameterJdbcTemplate db;

    public ActionController(NamedParameterJdbcTemplate db) {
        this.db = db;
    }

    public record Entry(long id, OffsetDateTime date, long userId, String name, String role,
                        String action, String reference, String before, String after, String reason) {}
    public record Page(List<Entry> items, boolean more) {}

    @GetMapping
    public Page list(@RequestParam(required=false) LocalDate from, @RequestParam(required=false) LocalDate to,
                     @RequestParam(defaultValue="") String q, @RequestParam(defaultValue="") String action,
                     @RequestParam(required=false) Long beforeId) {
        if (from != null && to != null && from.isAfter(to)) throw new IllegalArgumentException("Fechas inválidas.");
        var params = new MapSqlParameterSource("company", SecurityUtils.getCurrentCompanyId());
        String sql = "select * from auditoria_accion where empresa_id = :company";
        if (from != null) {
            sql += " and fecha >= :start";
            params.addValue("start", from.atStartOfDay(ZONE).toOffsetDateTime());
        }
        if (to != null) {
            sql += " and fecha < :end";
            params.addValue("end", to.plusDays(1).atStartOfDay(ZONE).toOffsetDateTime());
        }
        if (!q.isBlank()) {
            sql += " and (strpos(lower(nombre),lower(:q))>0 or strpos(lower(referencia),lower(:q))>0 or cast(usuario_id as text)=:q)";
            params.addValue("q", q.strip());
        }
        if (!action.isBlank()) {
            sql += " and accion = :action";
            params.addValue("action", action);
        }
        if (beforeId != null) {
            sql += " and id < :cursor";
            params.addValue("cursor", beforeId);
        }
        var rows = db.query(sql + " order by id desc limit " + (SIZE + 1), params,
                (r,n) -> new Entry(r.getLong("id"), r.getObject("fecha",OffsetDateTime.class)
                        .atZoneSameInstant(ZONE).toOffsetDateTime(), r.getLong("usuario_id"), r.getString("nombre"),
                        r.getString("rol"), r.getString("accion"), r.getString("referencia"), r.getString("anterior"),
                        r.getString("posterior"), r.getString("motivo")));
        return new Page(rows.subList(0, Math.min(SIZE,rows.size())), rows.size() > SIZE);
    }
}

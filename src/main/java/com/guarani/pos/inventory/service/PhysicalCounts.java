package com.guarani.pos.inventory.service;

import com.guarani.pos.company.repository.CompanyRepository;
import com.guarani.pos.inventory.dto.InventoryAdjustRequest;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@Service
public class PhysicalCounts {
    private final JdbcTemplate db;
    private final CompanyRepository companies;
    private final InventoryService inventory;

    public PhysicalCounts(JdbcTemplate db, CompanyRepository companies, InventoryService inventory) {
        this.db = db;
        this.companies = companies;
        this.inventory = inventory;
    }

    public record Count(@NotNull Long productId, @NotNull @Digits(integer=13, fraction=2) BigDecimal expected,
                        @NotNull @PositiveOrZero @Digits(integer=13, fraction=2) BigDecimal actual,
                        @Size(max=300) String note) {}
    public record Decision(@NotNull Boolean approve, @Size(max=300) String reason) {}
    public record Row(long id, long productId, String code, String product, String unit, BigDecimal expected,
                      BigDecimal actual, String status, String note, String counter, Instant date,
                      String reviewer, Instant resolved, String reason) {}

    public List<Row> list(long company, boolean history, int page) {
        return db.query("""
                select c.id, p.id, p.codigo, p.nombre, c.unidad, c.sistema, c.fisico, c.estado, c.observacion,
                       u.nombre_completo, c.fecha, r.nombre_completo, c.resuelto, c.motivo
                from inventario_conteo c
                join producto p on p.id=c.producto_id and p.empresa_id=c.empresa_id
                join usuario u on u.id=c.contado_por and u.empresa_id=c.empresa_id
                left join usuario r on r.id=c.revisado_por and r.empresa_id=c.empresa_id
                where c.empresa_id=? and (c.estado <> 'PENDIENTE')=?
                order by coalesce(c.resuelto,c.fecha) desc, c.id desc limit 25 offset ?
                """, (rs,n) -> new Row(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getString(8), rs.getString(9),
                rs.getString(10), rs.getTimestamp(11).toInstant(), rs.getString(12),
                rs.getTimestamp(13) == null ? null : rs.getTimestamp(13).toInstant(), rs.getString(14)),
                company, history, Math.max(0, page) * 25L);
    }

    @Transactional
    public void submit(long company, long user, Count count) {
        companies.lockForOperations(company);
        int inserted = db.update("""
                insert into inventario_conteo(empresa_id,producto_id,unidad,contado_por,sistema,fisico,observacion,estado)
                select p.empresa_id,p.id,p.unidad_medida,?,p.stock_actual,?,?,
                       case when p.stock_actual=? then 'COINCIDE' else 'PENDIENTE' end
                from producto p where p.empresa_id=? and p.id=? and p.activo and p.stock_actual=?
                and not exists (select 1 from inventario_conteo c where c.empresa_id=p.empresa_id
                                and c.producto_id=p.id and c.estado='PENDIENTE')
                on conflict (empresa_id,producto_id) where estado='PENDIENTE' do nothing
                """, user, count.actual(), count.note(), count.actual(), company, count.productId(), count.expected());
        if (inserted != 1) {
            throw new IllegalArgumentException("Hay un conteo pendiente o cambió el producto. Actualizá y verificá el stock.");
        }
    }

    @Transactional
    public void review(long company, long user, long id, Decision decision) {
        companies.lockForOperations(company);
        String reason = decision.reason() == null ? "" : decision.reason().strip();
        if (!decision.approve() && reason.isBlank()) throw new IllegalArgumentException("Indicá el motivo del rechazo.");

        // Resolve first so the stock trigger cannot invalidate this approval. Both writes roll back together.
        var changes = db.query("""
                update inventario_conteo c set estado=?, revisado_por=?, resuelto=clock_timestamp(), motivo=?
                from producto p where c.empresa_id=? and c.id=? and c.estado='PENDIENTE' and c.contado_por<>?
                  and p.id=c.producto_id and p.empresa_id=c.empresa_id and p.activo and p.stock_actual=c.sistema
                returning c.producto_id,c.fisico
                """, (r,n) -> new InventoryAdjustRequest(r.getLong(1),r.getBigDecimal(2),
                "Conteo físico #" + id + (reason.isBlank() ? "" : ": " + reason)),
                decision.approve() ? "APROBADO" : "RECHAZADO", user, reason, company, id, user);
        if (changes.isEmpty()) throw new IllegalArgumentException("El conteo ya no está disponible. Actualizá la lista.");
        if (decision.approve()) {
            var movement = inventory.adjustStock(company, user, changes.get(0));
            db.update("update inventario_conteo set movimiento_id=? where empresa_id=? and id=?",
                    movement.id(), company, id);
        }
    }
}

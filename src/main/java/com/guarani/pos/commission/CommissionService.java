package com.guarani.pos.commission;

import com.guarani.pos.company.repository.CompanyRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class CommissionService {
    private final JdbcTemplate db;
    private final CompanyRepository companies;

    public CommissionService(JdbcTemplate db, CompanyRepository companies) {
        this.db = db;
        this.companies = companies;
    }

    public record Balance(long id, String name, boolean active, BigDecimal rate, BigDecimal net,
                          long earned, long paid) {}
    public record Order(String number, LocalDateTime date, String status, BigDecimal rate,
                        BigDecimal net, long amount) {}
    public record Payment(long id, Instant date, String operator, String reference, long amount) {}

    public List<Balance> list(long company) {
        return db.query("""
                select u.id, u.nombre_completo, u.estado='ACTIVO' and u.rol_codigo='VENDEDOR',
                       u.comision_pct, coalesce(c.neto,0), coalesce(c.importe,0), coalesce(p.importe,0)
                from usuario u
                left join (select vendedor_id, sum(neto) neto, sum(importe) importe
                           from comision_pedido where empresa_id=? group by vendedor_id) c on c.vendedor_id=u.id
                left join (select vendedor_id, sum(importe) importe
                           from comision_pago where empresa_id=? group by vendedor_id) p on p.vendedor_id=u.id
                where u.empresa_id=? and (u.rol_codigo='VENDEDOR' or c.vendedor_id is not null or p.vendedor_id is not null)
                order by u.nombre_completo, u.id
                """, (r,n) -> new Balance(r.getLong(1), r.getString(2), r.getBoolean(3), r.getBigDecimal(4),
                r.getBigDecimal(5), r.getLong(6), r.getLong(7)), company, company, company);
    }

    public List<Order> orders(long company, long seller, int page) {
        return db.query("""
                select numero_operacion, fecha, estado, comision_pct, neto, importe
                from comision_pedido where empresa_id=? and vendedor_id=?
                order by fecha desc, numero_operacion desc limit 25 offset ?
                """, (r,n) -> new Order(r.getString(1), r.getTimestamp(2).toLocalDateTime(), r.getString(3),
                r.getBigDecimal(4), r.getBigDecimal(5), r.getLong(6)), company, seller, page * 25L);
    }

    public List<Payment> payments(long company, long seller, int page) {
        return db.query("""
                select p.id, p.fecha, u.nombre_completo, p.referencia, p.importe
                from comision_pago p join usuario u on u.id=p.registrado_por and u.empresa_id=p.empresa_id
                where p.empresa_id=? and p.vendedor_id=? order by p.id desc limit 25 offset ?
                """, (r,n) -> new Payment(r.getLong(1), r.getTimestamp(2).toInstant(), r.getString(3),
                r.getString(4), r.getLong(5)), company, seller, page * 25L);
    }

    @Transactional
    public void configure(long company, long seller, BigDecimal rate, BigDecimal previous) {
        companies.lockForOperations(company);
        if (rate.signum() < 0 || rate.compareTo(BigDecimal.valueOf(100)) > 0 || rate.scale() > 2)
            throw new IllegalArgumentException("Ingresá un porcentaje entre 0 y 100 con hasta dos decimales.");
        if (db.update("""
                update usuario set comision_pct=? where empresa_id=? and id=? and rol_codigo='VENDEDOR'
                and estado='ACTIVO' and comision_pct=?
                """, rate, company, seller, previous) != 1)
            throw new IllegalArgumentException("El vendedor o el porcentaje cambió. Actualizá los saldos.");
    }

    @Transactional
    public void pay(long company, long seller, long operator, long amount, long expectedPaid, String reference) {
        // Same lock as checkout and returns; a replay cannot spend the same balance twice.
        companies.lockForOperations(company);
        var balance = list(company).stream().filter(row -> row.id == seller).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Vendedor no encontrado."));
        if (balance.paid != expectedPaid || amount <= 0 || amount > balance.earned - balance.paid)
            throw new IllegalArgumentException("Pago duplicado o saldo insuficiente. Actualizá los saldos.");
        db.update("""
                insert into comision_pago(empresa_id,vendedor_id,registrado_por,importe,referencia)
                values (?,?,?,?,?)
                """, company, seller, operator, amount, reference.trim());
    }
}

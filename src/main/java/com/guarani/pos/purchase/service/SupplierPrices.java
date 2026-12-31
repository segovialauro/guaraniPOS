package com.guarani.pos.purchase.service;

import com.guarani.pos.auth.service.AuthorizationService;
import com.guarani.pos.purchase.security.PurchasePermission;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

@Service
public class SupplierPrices {
    private final JdbcTemplate db;
    private final AuthorizationService auth;

    public SupplierPrices(JdbcTemplate db, AuthorizationService auth) {
        this.db = db;
        this.auth = auth;
    }

    public record Price(long supplierId, String supplierName, BigDecimal cost, LocalDate date) {}
    public record Receipt(Price price, boolean active, String number, BigDecimal received) {}
    public record Comparison(List<Price> prices, List<Receipt> history, boolean more) {}

    // One weighted unit cost per purchase even when a product occurs on several lines.
    private static final String HISTORY = """
            select p.id product_id, s.id supplier_id, s.name, s.active, c.id purchase_id,
                   c.invoice_number, c.purchase_date, c.created_at, sum(d.received_quantity) received,
                   round(sum(d.cost_price*d.received_quantity)/sum(d.received_quantity),2) cost
            from compra c join compra_detalle d on d.compra_id=c.id
            join producto p on p.id=d.producto_id and p.empresa_id=c.empresa_id
            join proveedor s on s.id=c.proveedor_id and s.empresa_id=c.empresa_id
            where c.empresa_id=? and c.status <> 'ANULADA' and d.received_quantity>0 and d.cost_price>0
            """;
    private static final String GROUP = " group by p.id,s.id,c.id ";
    private static final String RECENT = " purchase_date desc, created_at desc, purchase_id desc ";

    private static Price price(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Price(rs.getLong("supplier_id"), rs.getString("name"), rs.getBigDecimal("cost"),
                rs.getObject("purchase_date", LocalDate.class));
    }

    Map<Long,List<Price>> latest(String prefix, String filter, Object... args) {
        var result = new HashMap<Long,List<Price>>();
        String sql = prefix + """
                select * from (
                  select distinct on (product_id,supplier_id) * from (
                """ + HISTORY + " and s.active and " + filter + GROUP + """
                  ) receipts order by product_id,supplier_id,
                """ + RECENT + ") latest order by product_id,cost,purchase_date desc,supplier_id";
        db.query(sql, rs -> {
            result.computeIfAbsent(rs.getLong("product_id"), k -> new ArrayList<>()).add(price(rs));
        }, args);
        return result;
    }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Comparison compare(long company, long user, long product, int page) {
        auth.checkPermission(company, user, PurchasePermission.COMPRAS_REGISTRAR);
        if (page < 0) throw new IllegalArgumentException("Página inválida.");
        var prices = latest("", "p.id=?", company, product).getOrDefault(product, List.of());
        var history = db.query(HISTORY + " and p.id=?" + GROUP + " order by " + RECENT + " limit 26 offset ?",
                (rs,n) -> new Receipt(price(rs), rs.getBoolean("active"), rs.getString("invoice_number"),
                        rs.getBigDecimal("received")), company, product, page * 25L);
        return new Comparison(prices, history.subList(0, Math.min(25, history.size())), history.size()>25);
    }
}

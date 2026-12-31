package com.guarani.pos.purchase.service;

import com.guarani.pos.auth.service.AuthorizationService;
import com.guarani.pos.company.repository.CompanyRepository;
import com.guarani.pos.purchase.dto.PurchaseCreateRequest;
import com.guarani.pos.purchase.dto.PurchaseItemRequest;
import com.guarani.pos.purchase.dto.PurchaseResponse;
import com.guarani.pos.purchase.security.PurchasePermission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

@Service
public class ReplenishmentService {
    private final JdbcTemplate db;
    private final AuthorizationService auth;
    private final CompanyRepository companies;
    private final PurchaseService purchases;
    private final SupplierPrices prices;

    public ReplenishmentService(JdbcTemplate db, AuthorizationService auth, CompanyRepository companies,
                                PurchaseService purchases, SupplierPrices prices) {
        this.prices = prices;
        this.db = db;
        this.auth = auth;
        this.companies = companies;
        this.purchases = purchases;
    }

    public record Alert(long low, long needed) {}
    public record Suggestion(long productId, String code, String name, String unit, BigDecimal stock,
                             BigDecimal minimum, BigDecimal incoming, BigDecimal suggested, BigDecimal cost,
                             List<SupplierPrices.Price> prices) {}
    public record Line(@NotNull Long productId, @NotNull BigDecimal expectedSuggestion,
                       @NotNull @Positive @Digits(integer=13, fraction=2) BigDecimal quantity,
                       @NotNull @Positive @Digits(integer=13, fraction=2) BigDecimal costPrice) {}
    public record Order(@NotNull Long supplierId, @NotBlank @Size(max=50) @Pattern(regexp="[a-zA-Z0-9][a-zA-Z0-9./_-]*") String number,
                        LocalDate dueDate, @NotEmpty @Size(max=500) List<@Valid @NotNull Line> lines) {}

    private static final String LOW_STOCK = """
            with incoming as (
              select d.producto_id, sum(greatest(d.quantity - d.received_quantity, 0)) as pending
              from compra c join compra_detalle d on d.compra_id=c.id
              where c.empresa_id=? and c.purchase_type='ORDEN' and c.status <> 'ANULADA'
                and c.receipt_status in ('PENDIENTE','RECIBIDA_PARCIAL')
              group by d.producto_id
            ), low_stock as (
              select p.id, p.codigo, p.nombre, p.unidad_medida, p.stock_actual, p.stock_minimo,
                     coalesce(i.pending,0) as incoming,
                     greatest(2*p.stock_minimo - p.stock_actual - coalesce(i.pending,0), 0) as suggested,
                     p.precio_costo
              from producto p left join incoming i on i.producto_id=p.id
              where p.empresa_id=? and p.activo and p.stock_minimo>0 and p.stock_actual<=p.stock_minimo
            )
            """;

    public Alert alert(long company) {
        return db.queryForObject(LOW_STOCK + "select count(*), count(*) filter(where suggested>0) from low_stock",
                (rs,n) -> new Alert(rs.getLong(1),rs.getLong(2)), company, company);
    }

    public List<Suggestion> suggestions(long company, long user) {
        auth.checkPermission(company, user, PurchasePermission.COMPRAS_REGISTRAR);
        var offers = prices.latest(LOW_STOCK, "p.id in (select id from low_stock where suggested>0)",
                company, company, company);
        return db.query(LOW_STOCK + """
                select * from low_stock order by suggested>0 desc, stock_actual<=0 desc, nombre, id
                """, (rs,n) -> new Suggestion(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4),
                rs.getBigDecimal(5),rs.getBigDecimal(6),rs.getBigDecimal(7),rs.getBigDecimal(8),rs.getBigDecimal(9),
                offers.getOrDefault(rs.getLong(1),List.of())),
                company, company);
    }

    @Transactional
    public PurchaseResponse order(long company, long user, Order order) {
        companies.lockForOperations(company);
        var available = new HashMap<Long, BigDecimal>();
        auth.checkPermission(company, user, PurchasePermission.COMPRAS_REGISTRAR);
        db.query(LOW_STOCK + "select id,suggested from low_stock", rs -> {
            available.put(rs.getLong(1), rs.getBigDecimal(2));
        }, company, company);
        List<PurchaseItemRequest> items = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (var line : order.lines()) {
            var suggested = available.remove(line.productId());
            if (suggested == null || suggested.signum() <= 0 || suggested.compareTo(line.expectedSuggestion()) != 0)
                throw new IllegalArgumentException("La sugerencia cambió o hay productos repetidos. Actualizá la reposición.");
            total = total.add(line.quantity().multiply(line.costPrice()));
            items.add(new PurchaseItemRequest(line.productId(), line.quantity(), line.costPrice()));
        }
        if (total.compareTo(new BigDecimal("9999999999999.99")) > 0 || total.compareTo(new BigDecimal("0.005")) < 0)
            throw new IllegalArgumentException("Revisá el importe total de la orden.");
        var today = LocalDate.now(ZoneId.of("America/Asuncion"));
        if (order.dueDate() != null && order.dueDate().isBefore(today))
            throw new IllegalArgumentException("El vencimiento no puede ser anterior a hoy.");
        return purchases.create(company, user, new PurchaseCreateRequest(order.supplierId(), "ORDEN",
                order.number().trim(), today, order.dueDate(), order.dueDate() == null ? "CONTADO" : "CREDITO",
                BigDecimal.ZERO, null, "Reposición de stock", items));
    }
}

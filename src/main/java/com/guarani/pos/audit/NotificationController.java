package com.guarani.pos.audit;

import com.guarani.pos.dashboard.service.ExpensePlans;
import com.guarani.pos.security.SecurityUtils;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.List;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auditoria/notificaciones")
public class NotificationController {
    private static final ZoneId PY = ZoneId.of("America/Asuncion");
    private final NamedParameterJdbcTemplate db;
    private final AdminAlerts alerts;

    private final ExpensePlans plans;

    public NotificationController(NamedParameterJdbcTemplate db, AdminAlerts alerts, ExpensePlans plans) {
        this.plans = plans;
        this.db = db;
        this.alerts = alerts;
    }

    public enum Category { STOCK, COBROS, PAGOS }
    public record Group(String kind, int count, BigDecimal amount, LocalDate due) {}
    public record Summary(LocalDate today, int pending, List<Group> groups) {}
    public record Item(String kind, long id, String name, String reference, LocalDate due,
                       BigDecimal amount, BigDecimal minimum) {}
    public record Page(List<Item> items, boolean more) {}

    // Both counts and drill-down use the same eligibility predicates.
    private static final String STOCK = """
        select case when p.stock_actual<=0 then 'AGOTADO' else 'BAJO' end as kind,
               p.id,p.nombre as name,p.codigo as ref,null::date as due,p.stock_actual as amount,p.stock_minimo as minimum
        from producto p where p.empresa_id=:company and p.activo
        and (p.stock_actual<=0 or (p.stock_minimo>0 and p.stock_actual<=p.stock_minimo))
        """;
    private static final String COBROS = """
        select case when p.fecha_vencimiento<:today then 'COBRO_VENCIDO' else 'COBRO_PROXIMO' end as kind,
               p.id,c.nombre as name,p.numero_pagare as ref,p.fecha_vencimiento as due,p.saldo as amount,null::numeric as minimum
        from pagare p join cliente c on c.id=p.cliente_id and c.empresa_id=p.empresa_id
        where p.empresa_id=:company and p.saldo>0 and p.estado not in ('PAGADO','ANULADO','REFINANCIADO')
        and p.fecha_vencimiento<=:week
        """;
    private static final String PAGOS = """
        select case when p.due_date is null then 'PAGO_SIN_FECHA'
                    when p.due_date<:today then 'PAGO_VENCIDO' else 'PAGO_PROXIMO' end as kind,
               p.id,s.name,p.invoice_number as ref,p.due_date as due,p.balance as amount,null::numeric as minimum
        from compra p join proveedor s on s.id=p.proveedor_id and s.empresa_id=p.empresa_id
        where p.empresa_id=:company and p.balance>0 and p.status in ('PENDIENTE','PARCIAL')
        and (p.due_date is null or p.due_date<=:week)
        """;

    private MapSqlParameterSource params(long company, LocalDate today) {
        return new MapSqlParameterSource("company",company).addValue("today",today).addValue("week",today.plusDays(7));
    }

    @GetMapping
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Summary summary() {
        long company = SecurityUtils.getCurrentCompanyId();
        LocalDate today = LocalDate.now(PY);
        var params = params(company,today);
        var groups = db.query("""
                select kind,count(*) as qty,sum(amount) as total,min(due) as first_due from (
                """ + STOCK + " union all " + COBROS + " union all " + PAGOS + """
                ) notices group by kind
                """,params,(r,n) -> new Group(r.getString("kind"),r.getInt("qty"),
                        r.getBigDecimal("total"),r.getObject("first_due",LocalDate.class)));

        // The earlier access deadline is the one that can interrupt service.
        db.query("""
                select e.licencia_vencimiento as license, s.status,
                       case when s.status='TRIAL' then cast(s.trial_ends_at as date) else s.end_date end as expires,
                       b.active,b.document_type,b.timbrado_validity
                from empresa e left join lateral (
                    select status,end_date,trial_ends_at from suscripcion_empresa
                    where company_id=e.id and status in ('ACTIVE','TRIAL') order by start_date desc limit 1
                ) s on lower(trim(e.codigo))<>'principal'
                left join lateral (
                    select active,document_type,timbrado_validity from configuracion_facturacion
                    where empresa_id=e.id order by id desc limit 1
                ) b on true where e.id=:company
                """,params,r -> {
            LocalDate license = r.getObject("license",LocalDate.class);
            LocalDate expires = r.getObject("expires",LocalDate.class);
            boolean subscription = expires != null && (license == null || !expires.isAfter(license));
            LocalDate due = subscription ? expires : license;
            if (due != null && !due.isAfter(today.plusDays(30))) {
                String type = !subscription ? "LICENCIA" : "TRIAL".equals(r.getString("status")) ? "PRUEBA" : "SUSCRIPCION";
                groups.add(new Group(type,1,null,due));
            }
            if (r.getBoolean("active") && ("FISCAL_PRINTER".equals(r.getString("document_type"))
                    || "ELECTRONICO".equals(r.getString("document_type")))) {
                String raw = r.getString("timbrado_validity");
                try {
                    LocalDate validity = LocalDate.parse(raw == null ? "" : raw.trim());
                    if (!validity.isAfter(today.plusDays(30))) groups.add(new Group("TIMBRADO",1,null,validity));
                } catch (DateTimeParseException invalid) {
                    groups.add(new Group("TIMBRADO_INVALIDO",1,null,null));
                }
            }
        });
        LocalDate month = today.withDayOfMonth(1);
        var excess = plans.excess(company,month);
        if (excess.signum()>0) groups.add(new Group("PRESUPUESTO",1,excess,null));
        var unpaid = plans.recurring(company,month).stream().filter(r -> !r.paid() && !r.due().isAfter(today)).toList();
        if (!unpaid.isEmpty()) groups.add(new Group("GASTOS",unpaid.size(),
                unpaid.stream().map(ExpensePlans.Recurring::amount).reduce(BigDecimal.ZERO,BigDecimal::add),unpaid.get(0).due()));
        return new Summary(today,alerts.pending(company),groups);
    }

    @GetMapping("/{category}")
    public Page details(@PathVariable Category category, @RequestParam(defaultValue="0") int page) {
        if (page < 0) throw new IllegalArgumentException("Consulta inválida.");
        var params = params(SecurityUtils.getCurrentCompanyId(),LocalDate.now(PY)).addValue("offset",page*30L);
        String source = switch (category) {
            case STOCK -> STOCK + " order by amount,id";
            case COBROS -> COBROS + " order by due,id";
            case PAGOS -> PAGOS + " order by due nulls last,id";
        };
        var rows = db.query(source + " limit 31 offset :offset",params,(r,n) ->
                new Item(r.getString("kind"),r.getLong("id"),r.getString("name"),r.getString("ref"),
                        r.getObject("due",LocalDate.class),r.getBigDecimal("amount"),r.getBigDecimal("minimum")));
        return new Page(rows.subList(0,Math.min(rows.size(),30)),rows.size()>30);
    }
}

package com.guarani.pos.dashboard.service;

import com.guarani.pos.treasury.TreasuryService;
import com.guarani.pos.audit.ActionLog;
import com.guarani.pos.company.repository.CompanyRepository;
import com.guarani.pos.cash.service.CashSessionService;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.util.List;
import java.util.UUID;

@Service
public class FinanceService {
    private static final ZoneId PY = ZoneId.of("America/Asuncion");
    private final JdbcTemplate db;

    private final ActionLog audit;

    private final ExpensePlans plans;
    private final CompanyRepository companies;
    private final TreasuryService treasury;
    private final CashSessionService cash;

    public FinanceService(JdbcTemplate db, ActionLog audit, ExpensePlans plans,
                          CompanyRepository companies, CashSessionService cash, TreasuryService treasury) {
        this.treasury = treasury;
        this.plans = plans;
        this.companies = companies;
        this.cash = cash;
        this.db = db;
        this.audit = audit;
    }

    public record ExpenseRequest(@NotNull LocalDate date,
            @NotBlank @Size(max=30) String category,
            @NotBlank @Size(max=160) String description,
            @NotNull @Positive @Digits(integer=13,fraction=2) BigDecimal amount, @NotNull UUID requestId,
            @Pattern(regexp="CAJA|BANCO") String method, @Size(max=100) String receipt, Long recurringId, Long accountId) {}
    public record Expense(long id, LocalDate date, String category, String description, BigDecimal amount, boolean voided,
                          String method,String receipt,Long recurringId,String account) {}
    public record Product(String code, String name, BigDecimal quantity, BigDecimal sales, BigDecimal profit, BigDecimal margin) {}
    public record Month(String month, BigDecimal sales, BigDecimal cost, long missing, BigDecimal gross, BigDecimal margin,
                        BigDecimal expenses, BigDecimal commissions, BigDecimal processorFees, BigDecimal result,
                        BigDecimal collected, BigDecimal supplierPayments, BigDecimal commissionsPaid, BigDecimal outflow, BigDecimal flow) {}
    public record Inventory(BigDecimal value, long unpriced, long negative) {}
    public record Horizon(String period, BigDecimal receivable, BigDecimal payable, BigDecimal net) {}
    public record Report(LocalDate today, List<Month> months, List<Product> products, Inventory inventory,
                         List<Horizon> forecast, List<Expense> expenses, ExpensePlans.Settings settings,
                         List<TreasuryService.Account> accounts, CashProjection projection) {}

    @Transactional
    public void register(long company,long user,ExpenseRequest request) {
        if (request.date().isAfter(LocalDate.now(PY)) || request.date().getYear()<2000)
            throw new IllegalArgumentException("Indicá la fecha en que se pagó el gasto.");
        companies.lockForOperations(company);
        if (Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from gasto_operativo where empresa_id=? and solicitud=?)",
                Boolean.class,company,request.requestId()))) return;
        plans.validate(company,request.category());
        if (request.recurringId()!=null) {
            var template = plans.recurring(company,request.date().withDayOfMonth(1)).stream()
                    .filter(r -> r.id()==request.recurringId() && !r.paid()).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("El gasto mensual ya fue pagado o no está disponible."));
            if (!template.category().equals(request.category()) || !template.description().equals(request.description().trim()))
                throw new IllegalArgumentException("La programación no coincide con el gasto.");
        }
        // Older clients did not supply a payment source. Never infer a cash withdrawal.
        String method = request.method()==null ? "SIN_DEFINIR" : request.method();
        if (!"BANCO".equals(method) && request.accountId()!=null)
            throw new IllegalArgumentException("Solo los gastos bancarios admiten una cuenta.");
        Long movement = null;
        if ("CAJA".equals(method)) {
            if (!request.date().equals(LocalDate.now(PY))) throw new IllegalArgumentException("Caja solo admite gastos de hoy.");
            var session = cash.getCurrent(company,user);
            if (session==null || !"ABIERTA".equals(session.status())) throw new IllegalArgumentException("Abrí tu caja primero.");
            if (request.amount().compareTo(session.expectedCash())>0)
                throw new IllegalArgumentException("El gasto supera el efectivo esperado.");
            movement = db.queryForObject("""
                    insert into caja_movimiento(caja_turno_id,empresa_id,usuario_id,tipo,monto,descripcion,origen)
                    values (?,?,?,'RETIRO',?,?,'GASTO') returning id
                    """,Long.class,session.id(),company,user,request.amount(),"Gasto: "+request.description().trim());
        }
        long id = db.queryForObject("""
                insert into gasto_operativo(empresa_id,registrado_por,fecha,categoria,concepto,monto,solicitud,
                    medio,comprobante,movimiento_id,recurrente_id)
                values (?,?,?,?,?,?,?,?,?,?,?) returning id
                """,Long.class,company,user,request.date(),request.category(),request.description().trim(),request.amount(),
                request.requestId(),method,request.receipt()==null?null:request.receipt().strip(),movement,request.recurringId());
        if ("BANCO".equals(method)) treasury.expense(company,user,id,request.accountId(),request.amount(),
                request.description().trim(),request.receipt());
        audit.record(company,user,"Gasto registrado","Gasto #" + id,null,
                request.category() + ": " + request.amount()+" · "+method,request.description().trim());
    }

    @Transactional
    public void cancel(long company,long user,long id) {
        companies.lockForOperations(company);
        var movements = db.queryForList("""
                select movimiento_id from gasto_operativo where empresa_id=? and id=?
                and anulado_en is null and movimiento_id is not null
                """,Long.class,company,id);
        if (!movements.isEmpty() && db.update("""
                update caja_movimiento m set estado='ANULADO',fecha_anulacion=current_timestamp,
                    usuario_anulacion_id=?,motivo_anulacion='Anulación de gasto'
                from caja_turno t where m.id=? and m.empresa_id=? and m.estado='ACTIVO' and m.origen='GASTO'
                    and t.id=m.caja_turno_id and t.empresa_id=m.empresa_id and t.estado='ABIERTA'
                """,user,movements.get(0),company)!=1)
            throw new IllegalArgumentException("No se puede anular un gasto de una caja cerrada.");
        var amounts = db.queryForList("""
                update gasto_operativo set anulado_por=?,anulado_en=current_timestamp
                where empresa_id=? and id=? and anulado_en is null returning monto
                """,BigDecimal.class,user,company,id);
        if (amounts.isEmpty()) throw new IllegalArgumentException("No se encontró el gasto activo.");
        treasury.refund(company,user,id,amounts.get(0));
        audit.record(company,user,"Gasto anulado","Gasto #" + id,"Monto: " + amounts.get(0),"Anulado: 0",null);
    }

    private static BigDecimal percent(BigDecimal profit,BigDecimal sales) {
        return profit==null || sales.signum()==0 ? null :
                profit.multiply(BigDecimal.valueOf(100)).divide(sales,2,RoundingMode.HALF_UP);
    }

    // Hibernate stores transaction timestamps in UTC. Expense dates are local business dates.
    private static final String PERIODS = """
        with months as (
          select d::date as start_date, (d+interval '1 month')::date as end_date,
                 d at time zone 'America/Asuncion' at time zone 'UTC' as lo,
                 (d+interval '1 month') at time zone 'America/Asuncion' at time zone 'UTC' as hi
          from generate_series(cast(? as timestamp),cast(? as timestamp),interval '1 month') d
        ), lines as (
          select m.start_date, d.producto_id, d.producto_codigo, d.producto_nombre,
                 d.cantidad-d.returned_quantity as units, d.subtotal as revenue,
                 round((d.cantidad-d.returned_quantity)*d.costo_unitario_venta,2) as cost,
                 coalesce(d.costo_unitario_venta,0)<=0 as missing
          from months m join venta v on v.fecha>=m.lo and v.fecha<m.hi
          join venta_detalle d on d.venta_id=v.id
          where v.empresa_id=? and v.estado in ('CONFIRMADA','DEVUELTA_PARCIAL') and d.cantidad>d.returned_quantity
        )
        """;

    private static final String MONTHS = PERIODS + """
        select m.start_date, coalesce(sum(l.revenue),0), coalesce(sum(l.cost),0), count(*) filter(where l.missing),
          (select coalesce(sum(g.monto),0) from gasto_operativo g where g.empresa_id=? and g.anulado_en is null
            and g.fecha>=m.start_date and g.fecha<m.end_date),
          (select coalesce(sum(c.importe),0) from comision_pedido c where c.empresa_id=? and c.fecha>=m.lo and c.fecha<m.hi),
          (select coalesce(sum(case when v.metodo_pago='CREDITO_CLIENTE' then coalesce(v.cuota_entrega,0) else v.total end),0)
            from venta v where v.empresa_id=? and v.fecha>=m.lo and v.fecha<m.hi and v.estado in ('CONFIRMADA','DEVUELTA_PARCIAL'))
          + (select coalesce(sum(a.monto),0) from pagare_pago a join pagare p on p.id=a.pagare_id
            where p.empresa_id=? and a.fecha_pago>=m.lo and a.fecha_pago<m.hi and p.estado<>'ANULADO'),
          (select coalesce(sum(a.amount),0) from compra_pago a join compra c on c.id=a.compra_id
            where c.empresa_id=? and c.status<>'ANULADA' and a.created_at>=m.lo and a.created_at<m.hi),
          (select coalesce(sum(c.importe),0) from comision_pago c where c.empresa_id=?
            and c.fecha>=m.lo at time zone 'UTC' and c.fecha<m.hi at time zone 'UTC'),
          (select coalesce(sum(lq.comision),0) from pos_liquidacion lq join tesoreria_movimiento t on t.id=lq.movimiento_id
            where t.empresa_id=? and t.fecha>=m.lo at time zone 'UTC' and t.fecha<m.hi at time zone 'UTC')
        from months m left join lines l on l.start_date=m.start_date
        group by m.start_date,m.end_date,m.lo,m.hi order by m.start_date desc
        """;

    private static final String TOP = PERIODS + """
        select max(producto_codigo),max(producto_nombre),sum(units),sum(revenue),sum(revenue-cost)
        from lines group by producto_id having not bool_or(missing)
        order by sum(revenue-cost) desc,producto_id limit 8
        """;

    static final String BALANCES = """
        with balances as (
          select fecha_vencimiento due, saldo incoming, 0 outgoing from pagare
            where empresa_id=? and saldo>0 and estado not in ('PAGADO','ANULADO','REFINANCIADO')
          union all
          select due_date,0,balance from compra
            where empresa_id=? and balance>0 and status in ('PENDIENTE','PARCIAL')
        )
        """;

    private static final String FORECAST = BALANCES + """
        , buckets as (
          select *,case when due is null then 5 when due<as_of then 0 when due<=as_of+7 then 1
            when due<=as_of+15 then 2 when due<=as_of+30 then 3 else 4 end bucket
          from balances cross join (select cast(? as date) as as_of) params
        )
        select period,coalesce(sum(incoming),0),coalesce(sum(outgoing),0)
        from (values (0,'Vencido'),(1,'Hoy a 7 días'),(2,'8 a 15 días'),(3,'16 a 30 días'),
            (4,'Más de 30 días'),(5,'Sin fecha')) as ranges(id,period)
        left join buckets on bucket=id group by id,period order by id
        """;

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Report report(long company, YearMonth month) {
        var today=LocalDate.now(PY);
        if (month.isAfter(YearMonth.from(today)) || month.getYear()<2000)
            throw new IllegalArgumentException("Mes fuera de rango.");
        var start=month.atDay(1);
        var months=db.query(MONTHS,(rs,n)->{
            var sales=rs.getBigDecimal(2);
            var cost=rs.getBigDecimal(3);
            long missing=rs.getLong(4);
            var expenses=rs.getBigDecimal(5);
            var commissions=rs.getBigDecimal(6);
            var collected=rs.getBigDecimal(7);
            var suppliers=rs.getBigDecimal(8);
            var paid=rs.getBigDecimal(9);
            var gross=missing==0 ? sales.subtract(cost) : null;
            var fees=rs.getBigDecimal(10);
            var result=gross==null ? null : gross.subtract(expenses).subtract(commissions).subtract(fees);
            var outflow=expenses.add(suppliers).add(paid).add(fees);
            return new Month(YearMonth.from(rs.getObject(1,LocalDate.class)).toString(),sales,missing==0?cost:null,
                    missing,gross,percent(gross,sales),expenses,commissions,fees,result,collected,suppliers,paid,outflow,collected.subtract(outflow));
        },start.minusMonths(5),start,company,company,company,company,company,company,company,company);
        var products=db.query(TOP,(rs,n)->new Product(rs.getString(1),rs.getString(2),rs.getBigDecimal(3),
                rs.getBigDecimal(4),rs.getBigDecimal(5),percent(rs.getBigDecimal(5),rs.getBigDecimal(4))),start,start,company);
        var inventory=db.queryForObject("""
                select coalesce(sum(stock_actual*precio_costo) filter(where stock_actual>0 and precio_costo>0),0),
                       count(*) filter(where stock_actual>0 and precio_costo<=0),count(*) filter(where stock_actual<0)
                from producto where empresa_id=?
                """,(rs,n)->new Inventory(rs.getBigDecimal(1),rs.getLong(2),rs.getLong(3)),company);
        var forecast=db.query(FORECAST,(rs,n)->new Horizon(rs.getString(1),rs.getBigDecimal(2),rs.getBigDecimal(3),
                rs.getBigDecimal(2).subtract(rs.getBigDecimal(3))),company,company,today);
        var expenses=db.query("""
                select g.id,g.fecha,g.categoria,g.concepto,g.monto,g.anulado_en is not null,g.medio,g.comprobante,g.recurrente_id,c.nombre
                from gasto_operativo g left join tesoreria_movimiento m
                  on m.empresa_id=g.empresa_id and m.gasto_id=g.id and m.tipo='GASTO'
                left join tesoreria_cuenta c on c.empresa_id=g.empresa_id and c.id=m.origen
                where g.empresa_id=? and g.fecha>=? and g.fecha<? order by g.fecha desc,g.id desc
                """,(rs,n)->new Expense(rs.getLong(1),rs.getObject(2,LocalDate.class),rs.getString(3),
                rs.getString(4),rs.getBigDecimal(5),rs.getBoolean(6),rs.getString(7),rs.getString(8),
                rs.getObject(9,Long.class),rs.getString(10)),company,start,start.plusMonths(1));
        var accounts=treasury.accounts(company);
        var banks=accounts.stream().map(TreasuryService.Account::balance).reduce(BigDecimal.ZERO,BigDecimal::add);
        var physical=cash.getHistory(company,null,null,"ABIERTA").stream()
                .map(s->s.expectedCash()).reduce(BigDecimal.ZERO,BigDecimal::add);
        var projection=CashProjection.load(db,plans,company,today,banks,physical);
        return new Report(today,months,products,inventory,forecast,expenses,plans.settings(company,start),accounts,projection);
    }
}

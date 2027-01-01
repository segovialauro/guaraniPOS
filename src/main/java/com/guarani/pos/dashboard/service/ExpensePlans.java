package com.guarani.pos.dashboard.service;

import com.guarani.pos.audit.ActionLog;
import com.guarani.pos.company.repository.CompanyRepository;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ExpensePlans {
    static final ZoneId PY = ZoneId.of("America/Asuncion");
    private static final List<String> DEFAULTS = List.of("ALQUILER","PERSONAL","SERVICIOS","TRANSPORTE","MARKETING","OTROS");
    private final JdbcTemplate db;
    private final CompanyRepository companies;
    private final ActionLog audit;

    public ExpensePlans(JdbcTemplate db, CompanyRepository companies, ActionLog audit) {
        this.db=db;
        this.companies=companies;
        this.audit=audit;
    }

    public record Category(@NotBlank @Size(max=30) String name) {}
    public record Budget(@NotNull LocalDate month, @NotNull @Positive @Digits(integer=13,fraction=2) BigDecimal amount) {}
    public record Template(@NotBlank @Size(max=30) String category, @NotBlank @Size(max=160) String description,
                           @NotNull @Positive @Digits(integer=13,fraction=2) BigDecimal amount, @NotNull LocalDate start) {}
    public record Recurring(long id, String category, String description, BigDecimal amount, LocalDate due, boolean paid) {}
    public record Settings(List<String> categories, BigDecimal budget, List<Recurring> recurring) {}

    List<String> categories(long company) {
        var names = new ArrayList<>(DEFAULTS);
        names.addAll(db.queryForList("select nombre from gasto_categoria where empresa_id=? order by nombre",String.class,company));
        return names;
    }

    void validate(long company, String category) {
        if (!categories(company).contains(category)) throw new IllegalArgumentException("Categoría no disponible.");
    }

    @Transactional
    public void add(long company,long user,Category request) {
        String name = request.name().strip().toUpperCase(Locale.ROOT);
        if (name.length()>30 || DEFAULTS.contains(name) || db.update("""
                insert into gasto_categoria(empresa_id,nombre) values (?,?) on conflict do nothing
                """,company,name)==0) throw new IllegalArgumentException("Categoría repetida o demasiado larga.");
        audit.record(company,user,"Categoría de gasto","Gastos",null,name,null);
    }

    private BigDecimal budget(long company, LocalDate month) {
        return db.queryForObject("select max(monto) from gasto_presupuesto where empresa_id=? and mes=?",
                BigDecimal.class,company,month);
    }

    @Transactional
    public void setBudget(long company,long user,Budget request) {
        LocalDate month = request.month();
        if (month.getDayOfMonth()!=1 || month.getYear()<2000 || month.isAfter(LocalDate.now(PY)))
            throw new IllegalArgumentException("Mes inválido.");
        companies.lockForOperations(company);
        BigDecimal previous = budget(company,month);
        db.update("""
                insert into gasto_presupuesto(empresa_id,mes,monto) values (?,?,?)
                on conflict (empresa_id,mes) do update set monto=excluded.monto
                """,company,month,request.amount());
        audit.record(company,user,"Presupuesto de gastos",YearMonth.from(month).toString(),
                previous==null?null:previous.toPlainString(),request.amount().toPlainString(),null);
    }

    @Transactional
    public void schedule(long company,long user,Template request) {
        validate(company,request.category());
        if (!YearMonth.from(request.start()).equals(YearMonth.now(PY)))
            throw new IllegalArgumentException("Elegí un día del mes actual.");
        var ids = db.queryForList("""
                insert into gasto_recurrente(empresa_id,categoria,concepto,monto,inicio) values (?,?,?,?,?)
                on conflict do nothing returning id
                """,Long.class,company,request.category(),request.description().strip(),request.amount(),request.start());
        if (ids.isEmpty()) throw new IllegalArgumentException("Este gasto mensual ya está programado.");
        audit.record(company,user,"Gasto programado","Mensual #"+ids.get(0),null,
                request.description()+" · "+request.amount(),request.start().toString());
    }

    @Transactional
    public void stop(long company,long user,long id) {
        companies.lockForOperations(company);
        if (db.update("update gasto_recurrente set fin=? where empresa_id=? and id=? and fin is null",
                YearMonth.now(PY).atDay(1),company,id)!=1) throw new IllegalArgumentException("Programación no disponible.");
        audit.record(company,user,"Programación detenida","Mensual #"+id,"Activa","Detenida",null);
    }

    // One virtual occurrence per month. A canceled payment reopens that occurrence.
    public List<Recurring> recurring(long company,LocalDate month) {
        YearMonth period = YearMonth.from(month);
        return db.query("""
                select r.*,exists(select 1 from gasto_operativo g where g.empresa_id=r.empresa_id
                    and g.recurrente_id=r.id and g.anulado_en is null and g.fecha>=? and g.fecha<?) paid
                from gasto_recurrente r where r.empresa_id=? and r.inicio<? and (r.fin is null or r.fin>?)
                order by extract(day from r.inicio),r.id
                """,(r,n)->new Recurring(r.getLong("id"),r.getString("categoria"),r.getString("concepto"),
                r.getBigDecimal("monto"),period.atDay(Math.min(period.lengthOfMonth(),r.getDate("inicio").toLocalDate().getDayOfMonth())),
                r.getBoolean("paid")),month,month.plusMonths(1),company,month.plusMonths(1),month);
    }

    Settings settings(long company,LocalDate month) {
        return new Settings(categories(company),budget(company,month),recurring(company,month));
    }

    public BigDecimal excess(long company,LocalDate month) {
        return db.queryForObject("""
                select coalesce(sum(g.monto),0)-coalesce(max(b.monto),0)
                from gasto_presupuesto b left join gasto_operativo g on g.empresa_id=b.empresa_id
                and g.fecha>=b.mes and g.fecha<b.mes+interval '1 month' and g.anulado_en is null
                where b.empresa_id=? and b.mes=?
                """,BigDecimal.class,company,month);
    }
}

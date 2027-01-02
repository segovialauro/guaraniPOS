package com.guarani.pos.treasury;

import com.guarani.pos.audit.ActionLog;
import com.guarani.pos.cash.dto.CashSessionResponse;
import com.guarani.pos.cash.service.CashSessionService;
import com.guarani.pos.company.repository.CompanyRepository;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class TreasuryService {
    private final JdbcTemplate db;
    private final CashSessionService cash;
    private final CompanyRepository companies;
    private final ActionLog audit;

    public TreasuryService(JdbcTemplate db, CashSessionService cash, CompanyRepository companies, ActionLog audit) {
        this.db=db;
        this.cash=cash;
        this.companies=companies;
        this.audit=audit;
    }

    public enum Type { INGRESO, EGRESO, TRANSFERENCIA, DEPOSITO, RETIRO }
    public record NewAccount(@NotBlank @Size(max=80) String name, @NotBlank @Size(max=80) String bank,
                             @Pattern(regexp="[0-9]{0,4}") String ending,
                             @NotNull @PositiveOrZero @Digits(integer=13,fraction=2) BigDecimal opening) {}
    public record Movement(@NotNull Type type, Long source, Long target,
                           @NotNull @Positive @Digits(integer=13,fraction=2) BigDecimal amount,
                           @NotBlank @Size(max=200) String description, @Size(max=100) String reference,
                           @NotNull UUID requestId) {}
    public record Review(@NotNull Long accountId, @NotNull Long lastId,
                         @NotNull @Digits(integer=13,fraction=2) BigDecimal statement,
                         @Size(max=200) String note, @NotNull UUID requestId) {}
    public record Account(long id,String name,String bank,String ending,BigDecimal opening,BigDecimal balance,long lastId) {}
    public record Summary(List<Account> accounts,BigDecimal banks,BigDecimal cash,BigDecimal total,BigDecimal myCash) {}
    public record Entry(long id,OffsetDateTime date,String type,Long source,Long target,BigDecimal amount,
                        String description,String reference,String actor,Long expenseId) {}
    public record Check(long id,long accountId,OffsetDateTime date,BigDecimal balance,BigDecimal statement,
                        BigDecimal difference,String note,String actor,long lastId) {}
    public record History(List<Entry> items,boolean more) {}

    public List<Account> accounts(long company) {
        return db.query("select * from tesoreria_saldo where empresa_id=? order by nombre",
                (r,n)->new Account(r.getLong("id"),r.getString("nombre"),r.getString("banco"),
                        r.getString("terminacion"),r.getBigDecimal("inicial"),r.getBigDecimal("saldo"),
                        r.getLong("ultimo")),company);
    }

    Account find(long company,long id) {
        return accounts(company).stream().filter(a->a.id()==id).findFirst()
                .orElseThrow(()->new IllegalArgumentException("Cuenta no disponible."));
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Summary summary(long company,long user) {
        var list=accounts(company);
        var banks=list.stream().map(Account::balance).reduce(BigDecimal.ZERO,BigDecimal::add);
        var sessions=cash.getHistory(company,null,null,"ABIERTA");
        var physical=sessions.stream().map(CashSessionResponse::expectedCash).reduce(BigDecimal.ZERO,BigDecimal::add);
        Long sessionId=db.queryForObject("""
                select max(id) from caja_turno where empresa_id=? and usuario_id=? and estado='ABIERTA'
                """,Long.class,company,user);
        var mine=sessions.stream().filter(s->s.id().equals(sessionId)).map(CashSessionResponse::expectedCash).findFirst().orElse(null);
        return new Summary(list,banks,physical,banks.add(physical),mine);
    }

    @Transactional
    public void create(long company,long user,NewAccount request) {
        companies.lockForOperations(company);
        var ids=db.queryForList("""
                insert into tesoreria_cuenta(empresa_id,nombre,banco,terminacion,inicial,creado_por)
                values (?,?,?,?,?,?) on conflict do nothing returning id
                """,Long.class,company,request.name().strip(),request.bank().strip(),request.ending(),request.opening(),user);
        if (ids.isEmpty()) throw new IllegalArgumentException("Ya existe una cuenta con ese nombre.");
        audit.record(company,user,"Cuenta bancaria",request.name().strip()+" #"+ids.get(0),null,
                "Saldo inicial: "+request.opening(),request.bank().strip());
    }

    @Transactional
    public void move(long company,long user,Movement m) {
        companies.lockForOperations(company);
        if (Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from tesoreria_movimiento where empresa_id=? and solicitud=?)
                """,Boolean.class,company,m.requestId()))) return;
        boolean debit=m.type()==Type.EGRESO || m.type()==Type.RETIRO || m.type()==Type.TRANSFERENCIA;
        boolean credit=m.type()==Type.INGRESO || m.type()==Type.DEPOSITO || m.type()==Type.TRANSFERENCIA;
        if (debit!=(m.source()!=null) || credit!=(m.target()!=null) || java.util.Objects.equals(m.source(),m.target()))
            throw new IllegalArgumentException("Revisá las cuentas de origen y destino.");
        Long cashId=null;
        if (m.type()==Type.DEPOSITO || m.type()==Type.RETIRO) {
            var session=cash.getCurrent(company,user);
            if (session==null) throw new IllegalArgumentException("Abrí tu propia caja antes de transferir.");
            boolean deposit=m.type()==Type.DEPOSITO;
            if (deposit && session.expectedCash().compareTo(m.amount())<0)
                throw new IllegalArgumentException("No hay suficiente efectivo en tu caja.");
            cashId=db.queryForObject("""
                    insert into caja_movimiento(empresa_id,caja_turno_id,usuario_id,tipo,monto,descripcion,origen)
                    values (?,?,?,?,?,?,'TESORERIA') returning id
                    """,Long.class,company,session.id(),user,deposit?"RETIRO":"INGRESO",m.amount(),
                    (deposit?"Depósito bancario: ":"Retiro bancario: ")+m.description().strip());
        }
        post(company,user,m.type().name(),m.source(),m.target(),m.amount(),m.description().strip(),
                m.reference(),m.requestId(),cashId,null);
    }

    // All writers hold the same company lock as cash closure and expense registration.
    long post(long company,long user,String type,Long source,Long target,BigDecimal amount,
                      String description,String reference,UUID key,Long cashId,Long expense) {
        var from=source==null?null:find(company,source);
        var to=target==null?null:find(company,target);
        if (from!=null && from.balance().compareTo(amount)<0)
            throw new IllegalArgumentException("Saldo bancario insuficiente.");
        long id=db.queryForObject("""
                insert into tesoreria_movimiento(empresa_id,usuario_id,tipo,origen,destino,monto,concepto,referencia,
                    solicitud,caja_id,gasto_id) values (?,?,?,?,?,?,?,?,?,?,?) returning id
                """,Long.class,company,user,type,source,target,amount,description,reference,key,cashId,expense);
        audit.record(company,user,"Movimiento bancario",type+" #"+id,
                balances(from,to,BigDecimal.ZERO),balances(from,to,amount),description+" · Gs. "+amount);
        return id;
    }

    private String balances(Account from,Account to,BigDecimal amount) {
        return (from==null?"":from.name()+": "+from.balance().subtract(amount))
                +(from!=null && to!=null?" · ":"")+(to==null?"":to.name()+": "+to.balance().add(amount));
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public void expense(long company,long user,long expense,Long account,BigDecimal amount,String description,String reference) {
        if (account==null) {
            if (!accounts(company).isEmpty()) throw new IllegalArgumentException("Elegí la cuenta bancaria del gasto.");
            return;
        }
        post(company,user,"GASTO",account,null,amount,description,reference,UUID.randomUUID(),null,expense);
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public void refund(long company,long user,long expense,BigDecimal amount) {
        var ids=db.queryForList("""
                select origen from tesoreria_movimiento where empresa_id=? and gasto_id=? and tipo='GASTO'
                """,Long.class,company,expense);
        if (!ids.isEmpty()) post(company,user,"ANULACION_GASTO",null,ids.get(0),amount,
                "Anulación del gasto #"+expense,null,UUID.randomUUID(),null,expense);
    }

    @Transactional
    public void review(long company,long user,Review request) {
        companies.lockForOperations(company);
        var account=find(company,request.accountId());
        if (request.lastId()!=account.lastId()) throw new IllegalArgumentException("El saldo cambió. Actualizá y compará de nuevo.");
        var diff=request.statement().subtract(account.balance());
        if (diff.signum()!=0 && (request.note()==null || request.note().isBlank()))
            throw new IllegalArgumentException("Indicá el motivo de la diferencia.");
        int added=db.update("""
                insert into tesoreria_conciliacion(empresa_id,usuario_id,cuenta_id,sistema,extracto,nota,ultimo,solicitud)
                values (?,?,?,?,?,?,?,?) on conflict do nothing
                """,company,user,account.id(),account.balance(),request.statement(),request.note(),account.lastId(),request.requestId());
        if (added>0) audit.record(company,user,"Conciliación bancaria",account.name(),"Sistema: "+account.balance(),
                "Extracto: "+request.statement()+" · Diferencia: "+diff,request.note());
    }

    public History history(long company,Long account,Long before) {
        var rows=db.query("""
                select m.*,u.nombre_completo from tesoreria_movimiento m
                join usuario u on u.id=m.usuario_id and u.empresa_id=m.empresa_id
                where m.empresa_id=? and (cast(? as bigint) is null or m.origen=? or m.destino=?)
                and m.id<? order by m.id desc limit 31
                """,(r,n)->new Entry(r.getLong("id"),r.getObject("fecha",OffsetDateTime.class),r.getString("tipo"),
                r.getObject("origen",Long.class),r.getObject("destino",Long.class),r.getBigDecimal("monto"),
                r.getString("concepto"),r.getString("referencia"),r.getString("nombre_completo"),r.getObject("gasto_id",Long.class)),
                company,account,account,account,before==null?Long.MAX_VALUE:before);
        return new History(rows.subList(0,Math.min(30,rows.size())),rows.size()>30);
    }

    public List<Check> checks(long company,long account) {
        return db.query("""
                select c.*,u.nombre_completo from tesoreria_conciliacion c join usuario u
                on u.id=c.usuario_id and u.empresa_id=c.empresa_id where c.empresa_id=? and c.cuenta_id=?
                order by c.id desc limit 30
                """,(r,n)->new Check(r.getLong("id"),account,r.getObject("fecha",OffsetDateTime.class),
                r.getBigDecimal("sistema"),r.getBigDecimal("extracto"),r.getBigDecimal("extracto").subtract(r.getBigDecimal("sistema")),
                r.getString("nota"),r.getString("nombre_completo"),r.getLong("ultimo")),company,account);
    }
}

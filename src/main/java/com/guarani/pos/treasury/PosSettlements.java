package com.guarani.pos.treasury;

import com.guarani.pos.audit.ActionLog;
import com.guarani.pos.company.repository.CompanyRepository;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class PosSettlements {
    private final JdbcTemplate db;
    private final CompanyRepository companies;
    private final TreasuryService treasury;
    private final ActionLog audit;

    public PosSettlements(JdbcTemplate db, CompanyRepository companies, TreasuryService treasury, ActionLog audit) {
        this.db=db;
        this.companies=companies;
        this.treasury=treasury;
        this.audit=audit;
    }

    public enum Method { TRANSFERENCIA, TARJETA_DEBITO, TARJETA_CREDITO, QR }
    public record Rule(@NotNull Method method, Long account,
                       @NotNull @PositiveOrZero @Digits(integer=2,fraction=2) BigDecimal rate) {}
    public record Pending(long id,String sale,String method,String reference,long account,
                          BigDecimal rate,BigDecimal gross,BigDecimal fee) {}
    public record Batch(long id,OffsetDateTime date,long account,String reference,String sales,
                        BigDecimal gross,BigDecimal fee) {}
    public record Panel(List<Rule> rules,List<Pending> pending,List<Batch> history) {}
    public record Match(@NotEmpty @Size(max=500) List<@NotNull Long> ids,
                        @NotBlank @Size(max=100) String reference,
                        @NotNull @Digits(integer=13,fraction=2) BigDecimal net) {}

    @Transactional(propagation=Propagation.MANDATORY)
    public void capture(long company,long sale) {
        db.update("""
            insert into pos_cobro(empresa_id,pago_id,cuenta_id,tasa)
            select v.empresa_id,p.id,c.cuenta_id,c.tasa from venta_pago p join venta v on v.id=p.venta_id
            join pos_medio c on c.empresa_id=v.empresa_id and c.metodo=p.metodo_pago
            where v.empresa_id=? and v.id=?
            """,company,sale);
    }

    private List<Rule> rules(long company) {
        return db.query("select metodo,cuenta_id,tasa from pos_medio where empresa_id=?",
            (r,n)->new Rule(Method.valueOf(r.getString(1)),r.getLong(2),r.getBigDecimal(3)),company);
    }

    @Transactional
    public void configure(long company,long user,Rule rule) {
        companies.lockForOperations(company);
        var old=rules(company).stream().filter(r->r.method()==rule.method()).findFirst();
        if (rule.account()==null) {
            db.update("delete from pos_medio where empresa_id=? and metodo=?",company,rule.method().name());
        } else {
            treasury.find(company,rule.account());
            db.update("""
                insert into pos_medio(empresa_id,metodo,cuenta_id,tasa) values (?,?,?,?)
                on conflict (empresa_id,metodo) do update set cuenta_id=excluded.cuenta_id,tasa=excluded.tasa
                """,company,rule.method().name(),rule.account(),rule.rate());
        }
        audit.record(company,user,"Medio de cobro POS",rule.method().name(),old.map(Rule::toString).orElse(null),
            rule.account()==null?"Desactivado":"Cuenta #"+rule.account()+" · "+rule.rate()+"%",null);
    }

    private List<Pending> pending(long company) {
        return db.query("""
            select id,numero_operacion,metodo_pago,referencia,cuenta_id,tasa,bruto,comision
            from pos_pendiente where empresa_id=? order by cuenta_id,id
            """,(r,n)->new Pending(r.getLong(1),r.getString(2),r.getString(3),r.getString(4),
              r.getLong(5),r.getBigDecimal(6),r.getBigDecimal(7),r.getBigDecimal(8)),company);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Panel panel(long company) {
        var history=db.query("""
            select m.id,m.fecha,coalesce(m.destino,m.origen),m.referencia,
                string_agg(distinct v.numero_operacion, ', '),sum(l.bruto),sum(l.comision)
            from tesoreria_movimiento m join pos_liquidacion l on l.movimiento_id=m.id
            join venta_pago p on p.id=l.pago_id join venta v on v.id=p.venta_id and v.empresa_id=m.empresa_id
            where m.empresa_id=? group by m.id order by m.id desc limit 30
            """,(r,n)->new Batch(r.getLong(1),r.getObject(2,OffsetDateTime.class),r.getLong(3),
                r.getString(4),r.getString(5),r.getBigDecimal(6),r.getBigDecimal(7)),company);
        return new Panel(rules(company),pending(company),history);
    }

    @Transactional
    public void settle(long company,long user,Match match) {
        companies.lockForOperations(company);
        var ids=new HashSet<>(match.ids());
        var rows=pending(company).stream().filter(p->ids.contains(p.id())).toList();
        if (rows.isEmpty() || rows.size()!=match.ids().size())
            throw new IllegalArgumentException("Hay cobros que ya no están pendientes. Actualizá la lista.");
        long account=rows.get(0).account();
        var net=BigDecimal.ZERO;
        for (var row:rows) {
            if (row.account()!=account || row.gross().signum()!=match.net().signum())
                throw new IllegalArgumentException("Seleccioná una sola cuenta y sentido.");
            net=net.add(row.gross()).subtract(row.fee());
        }
        if (net.compareTo(match.net())!=0)
            throw new IllegalArgumentException("El importe no coincide con el neto pendiente.");
        String ref=match.reference().strip();
        if (db.queryForObject("""
            select exists(select 1 from tesoreria_movimiento where empresa_id=? and (destino=? or origen=?)
              and lower(trim(referencia))=lower(?))
            """,Boolean.class,company,account,account,ref))
            throw new IllegalArgumentException("La referencia ya figura en esta cuenta.");
        boolean credit=net.signum()>0;
        long movement=treasury.post(company,user,credit?"INGRESO":"EGRESO",credit?null:account,
            credit?account:null,net.abs(),credit?"Acreditación POS":"Reversión POS",ref,UUID.randomUUID(),null,null);
        db.batchUpdate("insert into pos_liquidacion(movimiento_id,pago_id,bruto,comision) values (?,?,?,?)",
            rows,100,(ps,row)->{
                ps.setLong(1,movement);
                ps.setLong(2,row.id());
                ps.setBigDecimal(3,row.gross());
                ps.setBigDecimal(4,row.fee());
            });
    }
}

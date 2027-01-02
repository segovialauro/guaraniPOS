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
    public record Batch(long id,OffsetDateTime date,java.time.LocalDate bankDate,long account,String reference,String sales,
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
                string_agg(distinct v.numero_operacion, ', '),sum(l.bruto),sum(l.comision),m.fecha_extracto
            from tesoreria_movimiento m join pos_liquidacion l on l.movimiento_id=m.id
            join venta_pago p on p.id=l.pago_id join venta v on v.id=p.venta_id and v.empresa_id=m.empresa_id
            where m.empresa_id=? group by m.id order by m.id desc limit 30
            """,(r,n)->new Batch(r.getLong(1),r.getObject(2,OffsetDateTime.class),r.getObject(8,java.time.LocalDate.class),r.getLong(3),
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
        post(company,user,account,rows,net,ref,null);
    }

    private void post(long company,long user,long account,List<Pending> rows,BigDecimal net,String ref,java.time.LocalDate date) {
        boolean credit=net.signum()>0;
        long movement=treasury.post(company,user,credit?"INGRESO":"EGRESO",credit?null:account,
            credit?account:null,net.abs(),credit?"Acreditación POS":"Reversión POS",ref,UUID.randomUUID(),null,null);
        if(date!=null) db.update("update tesoreria_movimiento set fecha_extracto=? where id=?",date,movement);
        db.batchUpdate("insert into pos_liquidacion(movimiento_id,pago_id,bruto,comision) values (?,?,?,?)",
            rows,100,(ps,row)->{
                ps.setLong(1,movement);
                ps.setLong(2,row.id());
                ps.setBigDecimal(3,row.gross());
                ps.setBigDecimal(4,row.fee());
            });
    }

    public record Suggestion(BankStatement.Line line,String status,List<Long> suggested) {}
    public record Preview(List<Suggestion> rows,List<Pending> payments) {}
    public record Pick(int row,List<Long> ids) {}

    private static String key(String s) { return s.strip().toLowerCase(Locale.ROOT); }
    private static BigDecimal net(Pending p) { return p.gross().subtract(p.fee()); }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Preview preview(long company,long account,List<BankStatement.Line> lines) {
        treasury.find(company,account);
        var payments=pending(company).stream().filter(p->p.account()==account).toList();
        var refs=new HashSet<String>();
        var duplicates=new HashSet<String>();
        for(var l:lines) if(!refs.add(key(l.reference()))) duplicates.add(key(l.reference()));
        var existing=new HashSet<>(db.queryForList("""
                select lower(trim(referencia)) from tesoreria_movimiento
                where empresa_id=? and (destino=? or origen=?) and lower(trim(referencia))=any(?)
                """,String.class,company,account,account,refs.toArray(String[]::new)));
        var rows=new ArrayList<Suggestion>();
        for(var l:lines) {
            String ref=key(l.reference());
            if(existing.contains(ref) || duplicates.contains(ref)) {
                rows.add(new Suggestion(l,existing.contains(ref)?"Ya registrada":"Referencia repetida",null));
                continue;
            }
            var sameRef=payments.stream().filter(p->p.gross().signum()==l.amount().signum()
                && (ref.equals(key(p.sale())) || p.reference()!=null && ref.equals(key(p.reference())))).toList();
            var sameNet=payments.stream().filter(p->net(p).compareTo(l.amount())==0).toList();
            if(!sameRef.isEmpty() && sameRef.stream().map(PosSettlements::net).reduce(BigDecimal.ZERO,BigDecimal::add).compareTo(l.amount())==0)
                rows.add(new Suggestion(l,"Referencia y neto",sameRef.stream().map(Pending::id).toList()));
            else if(!sameRef.isEmpty()) rows.add(new Suggestion(l,"Referencia con diferencia",List.of()));
            else if(sameNet.size()==1) rows.add(new Suggestion(l,"Solo importe",List.of(sameNet.get(0).id())));
            else rows.add(new Suggestion(l,sameNet.isEmpty()?"Sin coincidencia":"Varias opciones",List.of()));
        }
        return new Preview(rows,payments);
    }

    @Transactional
    public void confirm(long company,long user,long account,List<BankStatement.Line> lines,List<Pick> picks) {
        companies.lockForOperations(company);
        var data=preview(company,account,lines);
        var remaining=new HashMap<Long,Pending>();
        data.payments().forEach(p->remaining.put(p.id(),p));
        var selected=new HashMap<Integer,List<Long>>();
        if(picks.isEmpty() || picks.size()>500) throw new IllegalArgumentException("Seleccioná entre 1 y 500 filas.");
        for(var pick:picks) {
            if(pick==null || pick.ids()==null || pick.ids().isEmpty() || pick.ids().size()>500 ||
                selected.put(pick.row(),pick.ids())!=null)
                throw new IllegalArgumentException("Selección de filas inválida.");
        }
        for(var suggestion:data.rows()) {
            var line=suggestion.line();
            var ids=selected.remove(line.row());
            if(ids==null) continue;
            if(suggestion.suggested()==null) throw new IllegalArgumentException("Referencia repetida o ya registrada en fila "+line.row());
            var rows=new ArrayList<Pending>();
            for(Long id:ids) {
                var p=remaining.remove(id);
                if(p==null || p.gross().signum()!=line.amount().signum())
                    throw new IllegalArgumentException("Cobro repetido o no disponible en fila "+line.row());
                rows.add(p);
            }
            var total=rows.stream().map(PosSettlements::net).reduce(BigDecimal.ZERO,BigDecimal::add);
            if(total.compareTo(line.amount())!=0)
                throw new IllegalArgumentException("El neto cambió o no coincide en fila "+line.row());
            post(company,user,account,rows,total,line.reference(),line.date());
        }
        if(!selected.isEmpty()) throw new IllegalArgumentException("La selección no corresponde al archivo.");
    }
}

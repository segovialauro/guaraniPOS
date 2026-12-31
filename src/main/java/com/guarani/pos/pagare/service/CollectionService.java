package com.guarani.pos.pagare.service;

import com.guarani.pos.company.repository.CompanyRepository;
import com.guarani.pos.pagare.model.Pagare;
import com.guarani.pos.pagare.repository.PagareRepository;
import com.guarani.pos.sale.dto.Financing;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.*;
import java.util.List;

@Service
public class CollectionService {
    private final JdbcTemplate db;
    private final CompanyRepository companies;
    private final PagareRepository notes;
    private final PagareService accounts;

    public CollectionService(JdbcTemplate db, CompanyRepository companies, PagareRepository notes, PagareService accounts) {
        this.db=db;
        this.companies=companies;
        this.notes=notes;
        this.accounts=accounts;
    }

    public record Contact(@NotNull @Pattern(regexp="LLAMADA|WHATSAPP|VISITA|NOTA|COMPROMISO") String type,
                          @NotBlank @Size(max=500) String detail, LocalDate date,
                          @Positive @Digits(integer=13,fraction=2) BigDecimal amount,
                          @NotNull BigDecimal expectedBalance) {}
    public record Reschedule(@NotNull BigDecimal expectedBalance, @Min(1) @Max(60) int count,
                             @NotNull @Pattern(regexp="SEMANAL|QUINCENAL|MENSUAL") String frequency,
                             @NotNull LocalDate first, @NotBlank @Size(max=300) String reason) {}
    public record Entry(long id, long noteId, String agent, Instant created, String type, String detail,
                        LocalDate date, BigDecimal amount, String closed, BigDecimal balance) {}

    public List<Entry> history(long company) {
        return db.query("""
                select g.*,u.nombre_completo from cobranza_gestion g
                join pagare p on p.id=g.pagare_id
                join usuario u on u.id=g.usuario_id and u.empresa_id=p.empresa_id
                where p.empresa_id=? order by g.id desc
                """,(rs,n)->new Entry(rs.getLong("id"),rs.getLong("pagare_id"),rs.getString("nombre_completo"),
                rs.getTimestamp("fecha").toInstant(),rs.getString("tipo"),rs.getString("detalle"),
                rs.getObject("compromiso_fecha",LocalDate.class),rs.getBigDecimal("compromiso_monto"),
                rs.getString("cierre"),rs.getBigDecimal("saldo")),company);
    }

    private Pagare lock(long company, long id, BigDecimal expected) {
        companies.lockForOperations(company);
        var note = notes.findByIdAndCompanyId(id,company)
                .orElseThrow(() -> new IllegalArgumentException("Documento no encontrado."));
        if (note.getSaldo().signum()<=0 || note.getSaldo().compareTo(expected)!=0 || "ANULADO".equals(note.getEstado()))
            throw new IllegalArgumentException("El saldo cambió o la cuenta está cerrada. Actualizá la cartera.");
        return note;
    }

    private void record(long id, long user, String type, String detail, BigDecimal balance, LocalDate date, BigDecimal amount) {
        db.update("""
                insert into cobranza_gestion(pagare_id,usuario_id,tipo,detalle,saldo,compromiso_fecha,compromiso_monto)
                values (?,?,?,?,?,?,?)
                """,id,user,type,detail.trim(),balance,date,amount);
    }

    @Transactional
    public void contact(long company,long user,long id,Contact request) {
        var note = lock(company,id,request.expectedBalance());
        boolean promise = "COMPROMISO".equals(request.type());
        if (promise) {
            if (request.date()==null || request.date().isBefore(LocalDate.now(ZoneId.of("America/Asuncion")))
                    || request.amount()==null || request.amount().compareTo(note.getSaldo())>0)
                throw new IllegalArgumentException("Revisá la fecha y el monto comprometido.");
            db.update("update cobranza_gestion set cierre='REEMPLAZADO' where pagare_id=? and compromiso_fecha is not null and cierre is null",id);
        }
        record(id,user,request.type(),request.detail(),note.getSaldo(),promise ? request.date():null,promise ? request.amount():null);
    }

    @Transactional
    public void refinance(long company,long user,long id,Reschedule request) {
        var note = lock(company,id,request.expectedBalance());
        var terms = new Financing(BigDecimal.ZERO,"EFECTIVO",request.count(),request.frequency(),BigDecimal.ZERO);
        var plan = terms.calculate(note.getSaldo(),request.first());
        record(id,user,"REFINANCIACION",request.count()+" cuotas · "+request.frequency()+" · "+request.first()
                +" · "+request.reason(),note.getSaldo(),null,null);
        db.update("update cobranza_gestion set cierre='REFINANCIADO' where pagare_id=? and compromiso_fecha is not null and cierre is null",id);
        accounts.replaceBalance(note,user,plan);
    }
}

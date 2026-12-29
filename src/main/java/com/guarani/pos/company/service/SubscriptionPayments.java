package com.guarani.pos.company.service;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.guarani.pos.company.dto.ClientLicenseUpdateRequest;
import com.guarani.pos.company.repository.CompanyRepository;
import com.guarani.pos.shared.exception.ForbiddenOperationException;
import com.guarani.pos.subscription.repository.CompanySubscriptionRepository;
import jakarta.validation.constraints.*;

@Service
public class SubscriptionPayments {
    public enum Method { EFECTIVO, TRANSFERENCIA, TARJETA, QR }
    public record Request(@NotNull UUID id, @NotNull LocalDate date,
            @NotNull @Min(1) @Max(999999999999L) Long amount, @NotNull Method method,
            @NotBlank @Size(max=100) String reference, @NotNull @Min(0) @Max(12) Integer months,
            @NotNull LocalDate expectedDueDate, @NotBlank String planCode) {}
    public record Payment(UUID id, long companyId, String companyName, String planCode,
            LocalDate date, long amount, Method method, String reference, int months,
            LocalDate previousDueDate, LocalDate newDueDate) {}
    public record Estimate(long companyId, String planCode, long monthlyAmount) {}

    public List<Estimate> estimates(String role, String tenant) {
        authorize(role, tenant);
        return db.query("""
                select distinct on (empresa_id, plan_codigo) empresa_id, plan_codigo,
                       round(importe::numeric / meses) as mensual
                from suscripcion_pago where meses > 0
                order by empresa_id, plan_codigo, fecha desc, creado desc
                """, (r, n) -> new Estimate(r.getLong(1), r.getString(2), r.getLong(3)));
    }

    private final JdbcTemplate db;
    private final CompanyRepository companies;
    private final CompanySubscriptionRepository subscriptions;
    private final ClientOnboardingService onboarding;

    public SubscriptionPayments(JdbcTemplate db, CompanyRepository companies,
            CompanySubscriptionRepository subscriptions, ClientOnboardingService onboarding) {
        this.db = db;
        this.companies = companies;
        this.subscriptions = subscriptions;
        this.onboarding = onboarding;
    }

    private void authorize(String role, String tenant) {
        if (!"ADMIN_EMPRESA".equals(role) || !"principal".equalsIgnoreCase(tenant)) {
            throw new ForbiddenOperationException("Solo el administrador principal puede consultar o registrar cobros.");
        }
    }

    public List<Payment> list(String role, String tenant, YearMonth month, Long companyId) {
        authorize(role, tenant);
        if ((month == null) == (companyId == null)) {
            throw new IllegalArgumentException("Indique un mes o una empresa.");
        }
        return query(month != null ? "p.fecha >= ? and p.fecha < ?" : "p.empresa_id = ?",
                month != null ? new Object[]{month.atDay(1), month.plusMonths(1).atDay(1)} : new Object[]{companyId});
    }

    private List<Payment> query(String filter, Object... args) {
        return db.query("""
                select p.*, e.nombre from suscripcion_pago p join empresa e on e.id=p.empresa_id
                """ + "where " + filter + " order by p.fecha desc, p.creado desc",
                (r, n) -> new Payment(r.getObject("id", UUID.class), r.getLong("empresa_id"),
                        r.getString("nombre"), r.getString("plan_codigo"), r.getObject("fecha", LocalDate.class),
                        r.getLong("importe"), Method.valueOf(r.getString("metodo")), r.getString("referencia"),
                        r.getInt("meses"), r.getObject("vencimiento_anterior", LocalDate.class),
                        r.getObject("vencimiento_nuevo", LocalDate.class)), args);
    }

    @Transactional
    public Payment record(String role, String tenant, long actor, long companyId, Request req) {
        authorize(role, tenant);
        var company = companies.lockForOperations(companyId);
        if (company == null || "principal".equalsIgnoreCase(company.getCode())) {
            throw new IllegalArgumentException("Seleccioná una empresa cliente.");
        }
        var previous = query("p.id = ?", req.id());
        if (!previous.isEmpty()) {
            var saved = previous.get(0);
            if (saved.companyId() == companyId && saved.amount() == req.amount() && saved.date().equals(req.date())
                    && saved.reference().equals(req.reference().strip()) && saved.method() == req.method()
                    && saved.months() == req.months() && saved.planCode().equals(req.planCode())
                    && saved.previousDueDate().equals(req.expectedDueDate())) return saved;
            throw new IllegalArgumentException("La solicitud ya se utilizó con otros datos.");
        }
        var subscription = subscriptions.findFirstByCompany_IdOrderByStartDateDesc(companyId)
                .orElseThrow(() -> new IllegalArgumentException("La empresa no tiene suscripción."));
        var due = company.getLicenseDueDate();
        if (!due.equals(req.expectedDueDate()) || !subscription.getPlan().getCode().equals(req.planCode())) {
            throw new IllegalArgumentException("Cambió el plan o el vencimiento. Actualizá el listado antes de cobrar.");
        }
        LocalDate today = LocalDate.now(java.time.ZoneId.of("America/Asuncion"));
        if (req.months() > 0 && !List.of("ACTIVE", "SUSPENDED").contains(subscription.getStatus())) {
            throw new IllegalArgumentException("Esta suscripción no admite renovaciones. Podés registrar solo el pago.");
        }
        if (req.date().isAfter(today)) throw new IllegalArgumentException("La fecha de pago no puede ser futura.");
        LocalDate next = req.months() == 0 ? due : (due.isBefore(today) ? today : due).plusMonths(req.months());
        int inserted = db.update("""
                insert into suscripcion_pago (id,empresa_id,usuario_id,plan_codigo,fecha,importe,metodo,referencia,
                    meses,vencimiento_anterior,vencimiento_nuevo)
                values (?,?,?,?,?,?,?,?,?,?,?) on conflict do nothing
                """, req.id(), companyId, actor, req.planCode(), req.date(), req.amount(), req.method().name(),
                req.reference().strip(), req.months(), due, next);
        if (inserted != 1) throw new IllegalArgumentException("Ya existe el cobro. Revisá el historial y la referencia.");
        if (req.months() > 0) {
            onboarding.updateLicenseDueDate(role, tenant, actor, companyId, new ClientLicenseUpdateRequest(next));
            if (subscription.getEndDate() != null && subscription.getEndDate().isBefore(next)) {
                subscription.setEndDate(next);
            }
        }
        return new Payment(req.id(), companyId, company.getName(), req.planCode(), req.date(), req.amount(),
                req.method(), req.reference().strip(), req.months(), due, next);
    }
}

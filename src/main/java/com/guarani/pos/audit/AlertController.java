package com.guarani.pos.audit;

import com.guarani.pos.company.repository.CompanyRepository;
import com.guarani.pos.security.SecurityUtils;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auditoria/alertas")
public class AlertController {
    private final AdminAlerts alerts;
    private final ActionLog log;

    private final CompanyRepository companies;

    public AlertController(AdminAlerts alerts, ActionLog log, CompanyRepository companies) {
        this.companies = companies;
        this.alerts = alerts;
        this.log = log;
    }

    public record Page(List<AdminAlerts.Alert> items, boolean more) {}

    @GetMapping
    public Page list(@RequestParam(defaultValue="false") boolean reviewed,
                     @RequestParam(required=false) Long beforeId) {
        var rows = alerts.list(SecurityUtils.getCurrentCompanyId(),reviewed,beforeId == null ? Long.MAX_VALUE : beforeId);
        return new Page(rows.subList(0,Math.min(30,rows.size())),rows.size()>30);
    }

    @GetMapping("/pendientes")
    public int pending() {
        return alerts.pending(SecurityUtils.getCurrentCompanyId());
    }

    @PostMapping("/{id}/revisar")
    public void review(@PathVariable long id) {
        alerts.review(SecurityUtils.getCurrentCompanyId(),SecurityUtils.getCurrentUserId(),id);
    }

    @GetMapping("/limites")
    public AdminAlerts.Limits limits() {
        return alerts.limits(SecurityUtils.getCurrentCompanyId());
    }

    @PutMapping("/limites")
    @Transactional
    public void save(@Valid @RequestBody AdminAlerts.Limits limits) {
        long company = SecurityUtils.getCurrentCompanyId();
        companies.lockForOperations(company);
        var previous = alerts.limits(company);
        if (previous.equals(limits)) return;
        alerts.save(company,limits);
        log.record(company,SecurityUtils.getCurrentUserId(),"Límites de alertas","Configuración",
                describe(previous),describe(limits),null);
    }

    private String describe(AdminAlerts.Limits l) {
        return "Descuento: " + l.discount() + "% · Anulaciones: " + l.cancellations()
                + " · Diferencia: " + l.difference() + " · Retiro: " + l.withdrawal() + " · Precio: " + l.price() + "%";
    }
}

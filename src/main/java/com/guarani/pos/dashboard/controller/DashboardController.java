package com.guarani.pos.dashboard.controller;

import com.guarani.pos.dashboard.dto.DashboardSummaryResponse;
import com.guarani.pos.dashboard.service.DashboardService;
import com.guarani.pos.auth.service.TemporaryPasswordService;
import org.springframework.jdbc.core.JdbcTemplate;
import com.guarani.pos.security.SecurityUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/dashboard")
public class DashboardController {

    private final DashboardService dashboardService;

    private final JdbcTemplate db;
    private final TemporaryPasswordService passwords;

    public DashboardController(DashboardService dashboardService, JdbcTemplate db, TemporaryPasswordService passwords) {
        this.dashboardService = dashboardService;
        this.db = db;
        this.passwords = passwords;
    }

    public record Setup(boolean password, boolean profile, boolean products, boolean employees, boolean cash, boolean sale) {}

    @GetMapping("/setup")
    public Setup setup() {
        Long id = SecurityUtils.getCurrentCompanyId();
        boolean passwordReady = !passwords.isRequired(id, SecurityUtils.getCurrentUserId());
        return db.queryForObject("""
                select exists(select 1 from empresa_perfil where empresa_id=e.id),
                       exists(select 1 from producto where empresa_id=e.id and activo),
                       exists(select 1 from usuario where empresa_id=e.id and estado='ACTIVO'
                              and rol_codigo in ('CAJERO','SUPERVISOR','VENDEDOR','DEPOSITO')),
                       exists(select 1 from caja_turno where empresa_id=e.id),
                       exists(select 1 from venta where empresa_id=e.id)
                from empresa e where e.id=?
                """, (r, n) -> new Setup(passwordReady, r.getBoolean(1), r.getBoolean(2),
                r.getBoolean(3), r.getBoolean(4), r.getBoolean(5)), id);
    }

    @GetMapping("/summary")
    public DashboardSummaryResponse summary() {
        return dashboardService.getSummary(SecurityUtils.getCurrentCompanyId());
    }
}

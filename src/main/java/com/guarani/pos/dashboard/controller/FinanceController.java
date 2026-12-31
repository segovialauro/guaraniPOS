package com.guarani.pos.dashboard.controller;

import com.guarani.pos.dashboard.service.FinanceService;
import com.guarani.pos.security.SecurityUtils;
import jakarta.validation.Valid;
import java.time.YearMonth;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/dashboard/finanzas")
public class FinanceController {
    private final FinanceService service;

    public FinanceController(FinanceService service) { this.service = service; }

    @GetMapping
    public FinanceService.Report report(@RequestParam String month) {
        try {
            return service.report(SecurityUtils.getCurrentCompanyId(), YearMonth.parse(month));
        } catch (java.time.format.DateTimeParseException e) {
            throw new IllegalArgumentException("Mes inválido.");
        }
    }

    @PostMapping("/gastos")
    public void expense(@Valid @RequestBody FinanceService.ExpenseRequest request) {
        service.register(SecurityUtils.getCurrentCompanyId(), SecurityUtils.getCurrentUserId(), request);
    }

    @PostMapping("/gastos/{id}/anular")
    public void cancel(@PathVariable long id) {
        service.cancel(SecurityUtils.getCurrentCompanyId(), SecurityUtils.getCurrentUserId(), id);
    }
}

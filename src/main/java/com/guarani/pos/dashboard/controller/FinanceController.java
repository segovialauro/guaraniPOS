package com.guarani.pos.dashboard.controller;

import com.guarani.pos.dashboard.service.ExpensePlans;
import com.guarani.pos.dashboard.service.FinanceService;
import com.guarani.pos.security.SecurityUtils;
import jakarta.validation.Valid;
import java.time.YearMonth;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/dashboard/finanzas")
public class FinanceController {
    private final FinanceService service;

    private final ExpensePlans plans;

    public FinanceController(FinanceService service,ExpensePlans plans) {
        this.service = service;
        this.plans = plans;
    }

    @PostMapping("/categorias")
    public void add(@Valid @RequestBody ExpensePlans.Category request) {
        plans.add(SecurityUtils.getCurrentCompanyId(), SecurityUtils.getCurrentUserId(), request);
    }

    @PostMapping("/presupuesto")
    public void budget(@Valid @RequestBody ExpensePlans.Budget request) {
        plans.setBudget(SecurityUtils.getCurrentCompanyId(), SecurityUtils.getCurrentUserId(), request);
    }

    @PostMapping("/recurrentes")
    public void schedule(@Valid @RequestBody ExpensePlans.Template request) {
        plans.schedule(SecurityUtils.getCurrentCompanyId(), SecurityUtils.getCurrentUserId(), request);
    }

    @PostMapping("/recurrentes/{id}/detener")
    public void stop(@PathVariable long id) {
        plans.stop(SecurityUtils.getCurrentCompanyId(), SecurityUtils.getCurrentUserId(), id);
    }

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

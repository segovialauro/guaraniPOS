package com.guarani.pos.budget.controller;

import com.guarani.pos.budget.dto.BudgetCreateRequest;
import com.guarani.pos.budget.dto.BudgetResponse;
import com.guarani.pos.budget.service.BudgetService;
import com.guarani.pos.security.SecurityUtils;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;
import com.guarani.pos.budget.dto.CheckoutPayment;
import com.guarani.pos.sale.dto.SaleResponse;

@RestController
@RequestMapping("/api/presupuestos")
public class BudgetController {

    private final BudgetService budgetService;

    public BudgetController(BudgetService budgetService) {
        this.budgetService = budgetService;
    }

    @GetMapping("/caja")
    public List<BudgetResponse> queue() {
        Long seller = "VENDEDOR".equals(SecurityUtils.getCurrentRole()) ? SecurityUtils.getCurrentUserId() : null;
        return budgetService.pending(SecurityUtils.getCurrentCompanyId(), seller);
    }

    @PostMapping("/{id}/enviar")
    public BudgetResponse send(@PathVariable Long id) {
        return budgetService.send(SecurityUtils.getCurrentCompanyId(), SecurityUtils.getCurrentUserId(), id);
    }

    @PostMapping("/{id}/retirar/{dispatch}")
    public BudgetResponse withdraw(@PathVariable Long id, @PathVariable UUID dispatch) {
        Long seller = "VENDEDOR".equals(SecurityUtils.getCurrentRole()) ? SecurityUtils.getCurrentUserId() : null;
        return budgetService.withdraw(SecurityUtils.getCurrentCompanyId(), seller, id, dispatch);
    }

    @PostMapping("/{id}/cobrar/{dispatch}")
    public SaleResponse collect(@PathVariable Long id, @PathVariable UUID dispatch, @Valid @RequestBody CheckoutPayment payment) {
        return budgetService.collect(SecurityUtils.getCurrentCompanyId(), SecurityUtils.getCurrentUserId(), id, dispatch, payment);
    }

    @GetMapping
    public List<BudgetResponse> findRecent() {
        Long seller = "VENDEDOR".equals(SecurityUtils.getCurrentRole()) ? SecurityUtils.getCurrentUserId() : null;
        return budgetService.findRecent(SecurityUtils.getCurrentCompanyId(), seller);
    }

    @PostMapping
    public BudgetResponse create(@Valid @RequestBody BudgetCreateRequest request) {
        return budgetService.create(
                SecurityUtils.getCurrentCompanyId(),
                SecurityUtils.getCurrentUserId(),
                request
        );
    }
    @PatchMapping("/{id}/estado")
    public BudgetResponse changeStatus(@PathVariable Long id, @RequestBody java.util.Map<String, String> payload) {
        return budgetService.changeStatus(
                SecurityUtils.getCurrentCompanyId(),
                id,
                payload.get("estado")
        );
    }

    @PostMapping("/{id}/convertir")
    public java.util.Map<String, Long> convertToSale(@PathVariable Long id) {
        Long saleId = budgetService.convertToSale(
                SecurityUtils.getCurrentCompanyId(),
                SecurityUtils.getCurrentUserId(),
                id
        );
        return java.util.Map.of("saleId", saleId);
    }

}

package com.guarani.pos.company.controller;

import java.time.YearMonth;
import java.util.List;
import org.springframework.web.bind.annotation.*;
import com.guarani.pos.company.service.SubscriptionPayments;
import com.guarani.pos.company.service.SubscriptionPayments.Payment;
import com.guarani.pos.security.SecurityUtils;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/admin/clientes")
public class SubscriptionPaymentController {
    private final SubscriptionPayments payments;

    public SubscriptionPaymentController(SubscriptionPayments payments) {
        this.payments = payments;
    }

    @GetMapping("/pagos/estimaciones")
    public List<SubscriptionPayments.Estimate> estimates() {
        return payments.estimates(SecurityUtils.getCurrentRole(), SecurityUtils.getCurrentTenant().tenantCode());
    }

    @GetMapping("/pagos")
    public List<Payment> list(@RequestParam(required=false) YearMonth month,
                              @RequestParam(required=false) Long companyId) {
        return payments.list(SecurityUtils.getCurrentRole(), SecurityUtils.getCurrentTenant().tenantCode(), month, companyId);
    }

    @PostMapping("/{companyId}/pagos")
    public Payment record(@PathVariable long companyId, @Valid @RequestBody SubscriptionPayments.Request request) {
        return payments.record(SecurityUtils.getCurrentRole(), SecurityUtils.getCurrentTenant().tenantCode(),
                SecurityUtils.getCurrentUserId(), companyId, request);
    }
}

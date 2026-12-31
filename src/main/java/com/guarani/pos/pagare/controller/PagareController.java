package com.guarani.pos.pagare.controller;

import com.guarani.pos.pagare.dto.PagareCreateRequest;
import com.guarani.pos.pagare.dto.PagarePaymentRequest;
import com.guarani.pos.pagare.dto.PagareResponse;
import com.guarani.pos.pagare.service.PagareService;
import com.guarani.pos.security.SecurityUtils;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/pagares")
public class PagareController {

    private final PagareService pagareService;

    public record Preview(@jakarta.validation.constraints.NotNull @jakarta.validation.constraints.Positive
                          @jakarta.validation.constraints.Digits(integer=13,fraction=2) java.math.BigDecimal total,
                          @jakarta.validation.constraints.NotNull java.time.LocalDate first,
                          @Valid @jakarta.validation.constraints.NotNull com.guarani.pos.sale.dto.Financing terms) {}

    @PostMapping("/simular")
    public com.guarani.pos.sale.dto.Financing.Plan simulate(@Valid @RequestBody Preview request) {
        return request.terms().calculate(request.total(),request.first());
    }

    @GetMapping(value="/plan/{saleId}",produces="application/pdf")
    public byte[] plan(@PathVariable Long saleId) {
        return pagareService.plan(SecurityUtils.getCurrentCompanyId(),saleId);
    }

    @GetMapping("/resumen")
    public PagareService.Summary summary() {
        return pagareService.summary(SecurityUtils.getCurrentCompanyId());
    }

    @GetMapping("/credito/{id}")
    public PagareService.Credit credit(@PathVariable Long id) {
        return pagareService.credit(SecurityUtils.getCurrentCompanyId(), id);
    }

    public record Limit(@jakarta.validation.constraints.NotNull @jakarta.validation.constraints.PositiveOrZero
                        @jakarta.validation.constraints.Digits(integer=13,fraction=2) java.math.BigDecimal amount) {}

    @PutMapping("/credito/{id}")
    public PagareService.Credit configure(@PathVariable Long id, @Valid @RequestBody Limit limit) {
        return pagareService.configure(SecurityUtils.getCurrentCompanyId(), id, limit.amount());
    }

    public PagareController(PagareService pagareService) {
        this.pagareService = pagareService;
    }

    @GetMapping
    public List<PagareResponse> findRecent() {
        return pagareService.findRecent(SecurityUtils.getCurrentCompanyId());
    }

    @GetMapping("/auditoria")
    public List<PagareResponse> findAuditHistory(@RequestParam(required = false) String from,
                                                 @RequestParam(required = false) String to,
                                                 @RequestParam(required = false) String status,
                                                 @RequestParam(required = false) String q) {
        return pagareService.findAuditHistory(
                SecurityUtils.getCurrentCompanyId(),
                from,
                to,
                status,
                q
        );
    }

    @PostMapping
    public PagareResponse create(@Valid @RequestBody PagareCreateRequest request) {
        return pagareService.create(
                SecurityUtils.getCurrentCompanyId(),
                SecurityUtils.getCurrentUserId(),
                request
        );
    }

    @PostMapping("/{id}/payments")
    public PagareResponse registerPayment(@PathVariable Long id, @Valid @RequestBody PagarePaymentRequest request) {
        return pagareService.registerPayment(
                SecurityUtils.getCurrentCompanyId(),
                SecurityUtils.getCurrentUserId(),
                id,
                request
        );
    }
}

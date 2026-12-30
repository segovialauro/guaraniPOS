package com.guarani.pos.commission;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;

import static com.guarani.pos.security.SecurityUtils.*;

@RestController
@RequestMapping("/api/comisiones")
public class CommissionController {
    private final CommissionService service;

    public CommissionController(CommissionService service) {
        this.service = service;
    }

    public record Rate(@NotNull @Digits(integer=3, fraction=2) BigDecimal rate,
                       @NotNull @Digits(integer=3, fraction=2) BigDecimal previous) {}
    public record Payment(@NotNull @Positive @Digits(integer=15, fraction=0) BigDecimal amount, @NotNull @PositiveOrZero Long expectedPaid,
                          @NotBlank @Size(max=120) String reference) {}

    @GetMapping
    public List<CommissionService.Balance> list() {
        return service.list(getCurrentCompanyId());
    }

    @GetMapping("/{id}/pedidos")
    public List<CommissionService.Order> orders(@PathVariable long id, @RequestParam(defaultValue="0") int page) {
        return service.orders(getCurrentCompanyId(), id, Math.max(0, page));
    }

    @GetMapping("/{id}/pagos")
    public List<CommissionService.Payment> payments(@PathVariable long id, @RequestParam(defaultValue="0") int page) {
        return service.payments(getCurrentCompanyId(), id, Math.max(0, page));
    }

    @PutMapping("/{id}")
    public void configure(@PathVariable long id, @Valid @RequestBody Rate rate) {
        service.configure(getCurrentCompanyId(), id, rate.rate(), rate.previous());
    }

    @PostMapping("/{id}/pagos")
    public void pay(@PathVariable long id, @Valid @RequestBody Payment payment) {
        service.pay(getCurrentCompanyId(), id, getCurrentUserId(), payment.amount().longValueExact(),
                payment.expectedPaid(), payment.reference());
    }
}

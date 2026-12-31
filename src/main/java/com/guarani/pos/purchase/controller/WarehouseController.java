package com.guarani.pos.purchase.controller;

import com.guarani.pos.purchase.service.PurchaseService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import java.util.List;

import static com.guarani.pos.security.SecurityUtils.*;

@RestController
@RequestMapping("/api/deposito")
public class WarehouseController {
    private final PurchaseService purchases;

    public WarehouseController(PurchaseService purchases) {
        this.purchases = purchases;
    }

    @GetMapping("/pendientes")
    public List<PurchaseService.PendingLine> pending() {
        return purchases.pendingReceipts(getCurrentCompanyId(), getCurrentUserId());
    }

    @PostMapping("/{id}/recibir")
    public void receive(@PathVariable Long id, @Valid @RequestBody PurchaseService.Receipt receipt) {
        purchases.receiveLine(getCurrentCompanyId(), getCurrentUserId(), id, receipt);
    }
}

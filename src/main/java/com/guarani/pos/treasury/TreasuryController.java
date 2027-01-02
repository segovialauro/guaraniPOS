package com.guarani.pos.treasury;

import com.guarani.pos.security.SecurityUtils;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/tesoreria")
public class TreasuryController {
    private final TreasuryService service;

    private final PosSettlements pos;

    public TreasuryController(TreasuryService service,PosSettlements pos) {
        this.service=service;
        this.pos=pos;
    }

    @GetMapping("/pos")
    public PosSettlements.Panel pos() {
        return pos.panel(SecurityUtils.getCurrentCompanyId());
    }

    @PutMapping("/pos/medios")
    public void configure(@Valid @RequestBody PosSettlements.Rule rule) {
        pos.configure(SecurityUtils.getCurrentCompanyId(),SecurityUtils.getCurrentUserId(),rule);
    }

    @PostMapping("/pos")
    public void settle(@Valid @RequestBody PosSettlements.Match match) {
        pos.settle(SecurityUtils.getCurrentCompanyId(),SecurityUtils.getCurrentUserId(),match);
    }

    @GetMapping
    public TreasuryService.Summary summary() {
        return service.summary(SecurityUtils.getCurrentCompanyId(), SecurityUtils.getCurrentUserId());
    }

    @PostMapping("/cuentas")
    public void create(@Valid @RequestBody TreasuryService.NewAccount request) {
        service.create(SecurityUtils.getCurrentCompanyId(), SecurityUtils.getCurrentUserId(), request);
    }

    @PostMapping("/movimientos")
    public void move(@Valid @RequestBody TreasuryService.Movement request) {
        service.move(SecurityUtils.getCurrentCompanyId(), SecurityUtils.getCurrentUserId(), request);
    }

    @GetMapping("/movimientos")
    public TreasuryService.History history(@RequestParam(required=false) Long account,
                                          @RequestParam(required=false) Long before) {
        return service.history(SecurityUtils.getCurrentCompanyId(),account,before);
    }

    @PostMapping("/conciliaciones")
    public void review(@Valid @RequestBody TreasuryService.Review request) {
        service.review(SecurityUtils.getCurrentCompanyId(), SecurityUtils.getCurrentUserId(), request);
    }

    @GetMapping("/conciliaciones")
    public List<TreasuryService.Check> checks(@RequestParam long account) {
        return service.checks(SecurityUtils.getCurrentCompanyId(), account);
    }
}

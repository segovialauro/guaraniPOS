package com.guarani.pos.inventory.controller;

import com.guarani.pos.inventory.service.PhysicalCounts;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import java.util.List;

import static com.guarani.pos.security.SecurityUtils.*;

@RestController
@RequestMapping("/api/inventario/conteos")
public class PhysicalCountController {
    private final PhysicalCounts counts;

    public PhysicalCountController(PhysicalCounts counts) {
        this.counts = counts;
    }

    @GetMapping
    public List<PhysicalCounts.Row> list(@RequestParam(defaultValue="false") boolean history,
                                         @RequestParam(defaultValue="0") int page) {
        return counts.list(getCurrentCompanyId(), history, page);
    }

    @PostMapping
    public void submit(@Valid @RequestBody PhysicalCounts.Count count) {
        counts.submit(getCurrentCompanyId(), getCurrentUserId(), count);
    }

    @PostMapping("/{id}/revision")
    public void review(@PathVariable long id, @Valid @RequestBody PhysicalCounts.Decision decision) {
        counts.review(getCurrentCompanyId(), getCurrentUserId(), id, decision);
    }
}

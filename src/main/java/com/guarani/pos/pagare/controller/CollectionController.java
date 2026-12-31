package com.guarani.pos.pagare.controller;

import com.guarani.pos.pagare.service.CollectionService;
import com.guarani.pos.security.SecurityUtils;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/cobranzas")
public class CollectionController {
    private final CollectionService service;

    public CollectionController(CollectionService service) { this.service=service; }

    @GetMapping
    public List<CollectionService.Entry> history() {
        return service.history(SecurityUtils.getCurrentCompanyId());
    }

    @PostMapping("/{id}")
    public void contact(@PathVariable long id,@Valid @RequestBody CollectionService.Contact request) {
        service.contact(SecurityUtils.getCurrentCompanyId(),SecurityUtils.getCurrentUserId(),id,request);
    }

    @PostMapping("/{id}/refinanciar")
    public void refinance(@PathVariable long id,@Valid @RequestBody CollectionService.Reschedule request) {
        service.refinance(SecurityUtils.getCurrentCompanyId(),SecurityUtils.getCurrentUserId(),id,request);
    }
}

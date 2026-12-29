package com.guarani.pos.company.controller;

import com.guarani.pos.company.service.CompanyProfileService;
import com.guarani.pos.company.service.CompanyProfileService.Profile;
import com.guarani.pos.security.SecurityUtils;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/config/mi-empresa")
public class CompanyProfileController {
    private final CompanyProfileService profiles;

    public CompanyProfileController(CompanyProfileService profiles) {
        this.profiles = profiles;
    }

    @GetMapping
    public Profile current() {
        return profiles.get(SecurityUtils.getCurrentCompanyId());
    }

    @PutMapping
    public Profile update(@Valid @RequestBody CompanyProfileService.Edit edit) {
        return profiles.save(SecurityUtils.getCurrentCompanyId(), edit);
    }
}

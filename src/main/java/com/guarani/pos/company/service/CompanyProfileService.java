package com.guarani.pos.company.service;

import com.guarani.pos.company.repository.CompanyRepository;
import jakarta.validation.constraints.*;
import java.util.Base64;
import java.util.Arrays;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CompanyProfileService {
    public record Edit(@NotBlank @Size(max=150) String name, @Size(max=20) String ruc,
                       @Size(max=150) String legalName, @Size(max=200) String address,
                       @Size(max=50) String phone, @Email @Size(max=150) String email,
                       @Size(max=350000) String logoDataUrl) {}
    public record Profile(String code, String name, String ruc, String legalName, String address,
                          String phone, String email, String logoDataUrl, boolean billingConfigured) {}

    private final JdbcTemplate db;
    private final CompanyRepository companies;

    public CompanyProfileService(JdbcTemplate db, CompanyRepository companies) {
        this.db = db;
        this.companies = companies;
    }

    @Transactional(readOnly=true)
    public Profile get(long id) {
        return db.queryForObject("""
                select e.codigo, e.nombre, e.ruc, p.razon_social, p.direccion, p.telefono, p.correo, p.logo,
                    exists(select 1 from configuracion_facturacion where empresa_id=e.id) as configured
                from empresa e left join empresa_perfil p on p.empresa_id=e.id where e.id=?
                """, (r,n) -> new Profile(r.getString("codigo"), r.getString("nombre"), r.getString("ruc"),
                r.getString("razon_social"), r.getString("direccion"), r.getString("telefono"),
                r.getString("correo"), r.getString("logo"), r.getBoolean("configured")), id);
    }

    @Transactional
    public Profile save(long id, Edit edit) {
        String logo = clean(edit.logoDataUrl());
        if (logo != null) validateLogo(logo);
        var company = companies.lockForOperations(id);
        if (company == null) throw new IllegalArgumentException("Empresa no encontrada.");
        company.setName(edit.name().strip());
        company.setRuc(clean(edit.ruc()));
        try {
            companies.saveAndFlush(company);
        } catch (DataIntegrityViolationException ex) {
            throw new IllegalArgumentException("No se pudo guardar el RUC. Revisá si ya está registrado.");
        }
        db.update("""
                insert into empresa_perfil (empresa_id, razon_social, direccion, telefono, correo, logo)
                values (?,?,?,?,?,?)
                on conflict (empresa_id) do update set razon_social=excluded.razon_social,
                    direccion=excluded.direccion, telefono=excluded.telefono, correo=excluded.correo, logo=excluded.logo
                """, id, clean(edit.legalName()), clean(edit.address()), clean(edit.phone()), clean(edit.email()), logo);
        return get(id);
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static void validateLogo(String url) {
        boolean png = url.startsWith("data:image/png;base64,");
        if (png || url.startsWith("data:image/jpeg;base64,")) {
            try {
                byte[] data = Base64.getDecoder().decode(url.substring(url.indexOf(',') + 1));
                byte[] signature = png ? new byte[]{-119,80,78,71,13,10,26,10} : new byte[]{-1,-40,-1};
                if (data.length <= 256 * 1024 && Arrays.equals(signature, Arrays.copyOf(data, signature.length))) return;
            } catch (IllegalArgumentException ignored) {
                // Invalid Base64 uses the same validation message as unsupported formats.
            }
        }
        throw new IllegalArgumentException("Usá un logo PNG o JPG de hasta 256 KB.");
    }
}

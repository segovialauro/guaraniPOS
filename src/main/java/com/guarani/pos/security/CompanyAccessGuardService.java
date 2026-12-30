package com.guarani.pos.security;

import com.guarani.pos.auth.service.TemporaryPasswordService;
import com.guarani.pos.tenant.TenantRegistryService;
import org.springframework.security.authentication.CredentialsExpiredException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.guarani.pos.auth.model.User;
import com.guarani.pos.auth.repository.UserRepository;
import com.guarani.pos.company.model.Company;
import com.guarani.pos.subscription.model.CompanySubscription;
import com.guarani.pos.subscription.repository.CompanySubscriptionRepository;

@Service
public class CompanyAccessGuardService {

    private static final String PRINCIPAL_TENANT_CODE = "principal";

    private final TenantRegistryService tenants;
    private final TemporaryPasswordService passwords;
    private final UserRepository userRepository;
    private final CompanySubscriptionRepository companySubscriptionRepository;

    public CompanyAccessGuardService(
            TenantRegistryService tenants, TemporaryPasswordService passwords,
            UserRepository userRepository,
            CompanySubscriptionRepository companySubscriptionRepository
    ) {
        this.tenants = tenants;
        this.passwords = passwords;
        this.userRepository = userRepository;
        this.companySubscriptionRepository = companySubscriptionRepository;
    }

    @Transactional(readOnly = true)
    public void validateSession(JwtUserDetails identity, long version, boolean changingPassword) {
        var tenant = tenants.resolveByCompanyIdAndCode(identity.companyId(), identity.tenantCode());
        User user = userRepository.findByIdAndCompanyId(identity.userId(), identity.companyId())
                .orElseThrow(() -> new CredentialsExpiredException("Sesión inválida."));
        if (!tenant.datasourceKey().equals(identity.datasourceKey())
                || !tenant.databaseMode().name().equals(identity.databaseMode())
                || !user.getRoleCode().equals(identity.role())
                || !user.getCedula().equals(identity.cedula())
                || user.getSessionVersion() != version) {
            throw new CredentialsExpiredException("Sesión inválida.");
        }
        validateAccess(user);
        if (!changingPassword && passwords.isRequired(identity.companyId(), identity.userId())) {
            throw new IllegalStateException("Debe cambiar su contraseña temporal.");
        }
    }

    public void validateAccess(User user) {
        Company company = user.getCompany();
        if ("SUPER_ADMIN".equals(user.getRoleCode()) &&
                (!isPrincipalTenant(company.getCode()) || company.getId() != 1L ||
                 user.getId() != 1L || !"1000001".equals(user.getCedula()))) {
            throw new IllegalStateException("Cuenta de plataforma inválida.");
        }
        if (!"ACTIVO".equalsIgnoreCase(user.getStatus())) {
            throw new IllegalStateException("Tu usuario ya no tiene acceso activo.");
        }

        if (!"ACTIVA".equalsIgnoreCase(company.getStatus())) {
            throw new IllegalStateException("La empresa se encuentra suspendida o inactiva.");
        }

        if (!"ACTIVA".equalsIgnoreCase(company.getLicenseStatus())) {
            throw new IllegalStateException("La licencia de la empresa no esta activa.");
        }

        if (company.getLicenseDueDate() == null || company.getLicenseDueDate().isBefore(LocalDate.now())) {
            throw new IllegalStateException("La licencia de la empresa esta vencida.");
        }

        if (isPrincipalTenant(company.getCode())) {
            return;
        }

        CompanySubscription subscription = companySubscriptionRepository
                .findFirstByCompany_IdAndStatusInOrderByStartDateDesc(company.getId(), List.of("ACTIVE", "TRIAL"))
                .orElseThrow(() -> new IllegalStateException("La empresa no tiene una suscripcion habilitada."));

        validateSubscriptionDates(subscription);
    }

    private void validateSubscriptionDates(CompanySubscription subscription) {
        String status = subscription.getStatus() == null ? "" : subscription.getStatus().trim().toUpperCase(Locale.ROOT);

        if ("ACTIVE".equals(status)) {
            if (subscription.getEndDate() != null && subscription.getEndDate().isBefore(LocalDate.now())) {
                throw new IllegalStateException("La suscripcion activa ya vencio.");
            }
            return;
        }

        if ("TRIAL".equals(status)) {
            LocalDateTime trialEndsAt = subscription.getTrialEndsAt();
            if (trialEndsAt != null && trialEndsAt.isBefore(LocalDateTime.now())) {
                throw new IllegalStateException("El periodo de prueba ya vencio.");
            }
            return;
        }

        throw new IllegalStateException("La suscripcion de la empresa no permite el acceso.");
    }

    private boolean isPrincipalTenant(String tenantCode) {
        return tenantCode != null && PRINCIPAL_TENANT_CODE.equalsIgnoreCase(tenantCode.trim());
    }
}

package com.guarani.pos.auth.service;

import com.guarani.pos.security.CompanyAccessGuardService;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.guarani.pos.auth.dto.LoginRequest;
import com.guarani.pos.auth.dto.LoginResponse;
import com.guarani.pos.auth.dto.QuickPinRequest;
import com.guarani.pos.auth.dto.ChangeTemporaryPasswordRequest;
import com.guarani.pos.auth.model.User;
import com.guarani.pos.auth.repository.UserRepository;
import com.guarani.pos.company.model.Company;
import com.guarani.pos.company.repository.CompanyRepository;
import com.guarani.pos.tenant.TenantRegistryService;
import com.guarani.pos.tenant.TenantResolution;

@Service
public class AuthService {

    private final CompanyAccessGuardService access;
    private final QuickPinProtector protector;
    private final CompanyRepository companyRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final TenantRegistryService tenantRegistryService;
    private final TemporaryPasswordService temporaryPasswordService;
    private final LoginAttemptGuardService loginAttemptGuardService;

    public AuthService(CompanyAccessGuardService access, QuickPinProtector protector,
                       CompanyRepository companyRepository,
                       UserRepository userRepository,
                       PasswordEncoder passwordEncoder,
                       JwtService jwtService,
                       TenantRegistryService tenantRegistryService,
                       TemporaryPasswordService temporaryPasswordService,
                       LoginAttemptGuardService loginAttemptGuardService) {
        this.access = access;
        this.protector = protector;
        this.companyRepository = companyRepository;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.tenantRegistryService = tenantRegistryService;
        this.temporaryPasswordService = temporaryPasswordService;
        this.loginAttemptGuardService = loginAttemptGuardService;
    }

    @Transactional(readOnly = true)
    public LoginResponse login(LoginRequest request, String clientIp) {
        String tenantCode = normalizeRequired(request.tenantCode(), "El codigo de empresa es obligatorio.");
        String cedula = normalizeRequired(request.cedula(), "La cedula es obligatoria.");
        String password = normalizeRequired(request.password(), "La contrasena es obligatoria.");

        loginAttemptGuardService.checkLoginAllowed(tenantCode, cedula, clientIp);

        Company company = resolveCompany(tenantCode);
        User user = userRepository.findByCompanyIdAndCedula(company.getId(), cedula)
                .orElseThrow(() -> invalidLogin(tenantCode, cedula, clientIp));

        if (!matchesPassword(password, user.getPasswordHash())) {
            throw invalidLogin(tenantCode, cedula, clientIp);
        }

        access.validateAccess(user);
        loginAttemptGuardService.clearLoginFailures(tenantCode, cedula, clientIp);
        return buildResponse(user);
    }

    @Transactional(readOnly = true)
    public LoginResponse quickPin(QuickPinRequest request, String clientIp) {
        String tenantCode = normalizeRequired(request.tenantCode(), "El codigo de empresa es obligatorio.");
        String pin = normalizeRequired(request.pin(), "El PIN es obligatorio.");

        loginAttemptGuardService.checkQuickPinAllowed(tenantCode, clientIp);

        Company company = resolveCompany(tenantCode);
        User user = userRepository.findByCompanyIdAndQuickPin(company.getId(), protector.protect(company.getId(), pin))
                .orElseThrow(() -> invalidQuickPin(tenantCode, clientIp));

        if (!"ACTIVO".equals(user.getStatus())
                || !("CAJERO".equals(user.getRoleCode()) || "SUPERVISOR".equals(user.getRoleCode()))) {
            throw invalidQuickPin(tenantCode, clientIp);
        }
        access.validateAccess(user);
        loginAttemptGuardService.clearQuickPinFailures(tenantCode, clientIp);
        return buildResponse(user);
    }

    @Transactional
    public LoginResponse changeTemporaryPassword(Long companyId, Long userId, ChangeTemporaryPasswordRequest request) {
        companyRepository.lockForOperations(companyId);
        if (!temporaryPasswordService.isRequired(companyId, userId)) {
            throw new IllegalArgumentException("No hay un cambio de contraseña pendiente.");
        }
        User user = userRepository.findByIdAndCompanyId(userId, companyId)
                .orElseThrow(() -> new IllegalArgumentException("Usuario no encontrado."));

        String newPassword = normalizeRequired(request.newPassword(), "La nueva contraseña es obligatoria.");
        if (newPassword.length() < 6 || matchesPassword(newPassword, user.getPasswordHash())) {
            throw new IllegalArgumentException("Usá una contraseña diferente de al menos 6 caracteres.");
        }
        user.invalidateSessions();
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        userRepository.save(user);
        temporaryPasswordService.clearRequired(companyId, userId);
        return buildResponse(user);
    }

    private Company resolveCompany(String tenantCode) {
        TenantResolution tenant = tenantRegistryService.resolveByTenantCode(tenantCode);
        return companyRepository.findById(tenant.companyId())
                .orElseThrow(() -> new IllegalArgumentException("Empresa no encontrada."));
    }

    private LoginResponse buildResponse(User user) {
        TenantResolution tenantResolution = tenantRegistryService.resolveByCompanyId(user.getCompany().getId());
        boolean mustChangePassword = temporaryPasswordService.isRequired(user.getCompany().getId(), user.getId());
        return new LoginResponse(
                jwtService.generateToken(user, tenantResolution),
                user.getCompany().getCode(),
                user.getCompany().getName(),
                user.getId(),
                user.getFullName(),
                user.getRoleCode(),
                mustChangePassword
        );
    }

    private String normalizeRequired(String value, String message) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException(message);
        }
        return value.trim();
    }

    private boolean matchesPassword(String rawPassword, String encodedPassword) {
        try {
            return passwordEncoder.matches(rawPassword, encodedPassword);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private IllegalArgumentException invalidLogin(String tenantCode, String cedula, String clientIp) {
        loginAttemptGuardService.registerLoginFailure(tenantCode, cedula, clientIp);
        return new IllegalArgumentException("Usuario o contrasena invalidos.");
    }

    private IllegalArgumentException invalidQuickPin(String tenantCode, String clientIp) {
        loginAttemptGuardService.registerQuickPinFailure(tenantCode, clientIp);
        return new IllegalArgumentException("PIN invalido.");
    }
}

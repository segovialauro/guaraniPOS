package com.guarani.pos.auth.service;

import java.util.List;
import com.guarani.pos.subscription.service.SubscriptionAccessService;
import java.util.Locale;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.guarani.pos.auth.dto.UserAdminRequest;
import com.guarani.pos.auth.dto.UserAdminResponse;
import com.guarani.pos.auth.model.User;
import com.guarani.pos.auth.repository.UserRepository;
import com.guarani.pos.company.model.Company;
import com.guarani.pos.company.repository.CompanyRepository;

@Service
public class UserAdminService {
    static final java.util.Set<String> EMPLOYEE_ROLES = java.util.Set.of("CAJERO", "SUPERVISOR", "VENDEDOR", "DEPOSITO");

    private final UserRepository userRepository;
    private final CompanyRepository companyRepository;
    private final QuickPinProtector protector;
    private final SubscriptionAccessService subscriptions;
    private final PasswordEncoder passwordEncoder;

    public UserAdminService(UserRepository userRepository,
                            CompanyRepository companyRepository,
                            PasswordEncoder passwordEncoder, QuickPinProtector protector,
                            SubscriptionAccessService subscriptions) {
        this.protector = protector;
        this.subscriptions = subscriptions;
        this.userRepository = userRepository;
        this.companyRepository = companyRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional(readOnly = true)
    public List<UserAdminResponse> findAll(Long companyId) {
        return userRepository.findByCompanyIdOrderByFullNameAsc(companyId).stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public UserAdminResponse create(Long companyId, UserAdminRequest request) {
        companyRepository.lockForOperations(companyId);
        if (request.active()) checkCapacity(companyId);
        Company company = companyRepository.findById(companyId)
                .orElseThrow(() -> new IllegalArgumentException("Empresa no encontrada."));

        String cedula = normalizeRequired(request.cedula(), "La cedula es obligatoria.");
        String roleCode = normalizeRole(request.roleCode());
        String quickPin = protector.protect(companyId, normalizeQuickPin(request.quickPin()));

        validateUnique(companyId, cedula, quickPin, null);

        User user = new User();
        user.setCompany(company);
        user.setCedula(cedula);
        user.setFullName(normalizeRequired(request.fullName(), "El nombre es obligatorio."));
        String password = request.password().trim();
        if (password.length() < 6) throw new IllegalArgumentException("La contraseña debe tener al menos 6 caracteres.");
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setQuickPin(quickPin);
        user.setRoleCode(roleCode);
        user.setStatus(request.active() ? "ACTIVO" : "INACTIVO");

        return toResponse(userRepository.save(user));
    }

    @Transactional
    public void changeStatus(Long companyId, Long userId, boolean active) {
        companyRepository.lockForOperations(companyId);
        User user = userRepository.findByIdAndCompanyId(userId, companyId)
                .orElseThrow(() -> new IllegalArgumentException("Usuario no encontrado."));

        if (!EMPLOYEE_ROLES.contains(user.getRoleCode())) {
            throw new IllegalArgumentException("No se puede cambiar el estado del administrador desde Usuarios.");
        }
        if (active && !"ACTIVO".equals(user.getStatus())) checkCapacity(companyId);
        if (!active) user.invalidateSessions();
        user.setStatus(active ? "ACTIVO" : "INACTIVO");
        userRepository.save(user);
    }

    private void checkCapacity(Long companyId) {
        Integer max = subscriptions.getActivePlan(companyId).getMaxUsers();
        if (max != null && userRepository.countActiveUsers(companyId) >= max) {
            throw new IllegalArgumentException("Se alcanzó el límite de usuarios activos del plan.");
        }
    }

    private void validateUnique(Long companyId, String cedula, String quickPin, Long currentId) {
        boolean cedulaExists = currentId == null
                ? userRepository.existsByCompanyIdAndCedulaIgnoreCase(companyId, cedula)
                : userRepository.existsByCompanyIdAndCedulaIgnoreCaseAndIdNot(companyId, cedula, currentId);

        if (cedulaExists) {
            throw new IllegalArgumentException("Ya existe un usuario con esa cedula.");
        }

        if (quickPin != null) {
            boolean pinExists = currentId == null
                    ? userRepository.existsByCompanyIdAndQuickPin(companyId, quickPin)
                    : userRepository.existsByCompanyIdAndQuickPinAndIdNot(companyId, quickPin, currentId);

            if (pinExists) {
                throw new IllegalArgumentException("Ya existe un usuario con ese PIN.");
            }
        }
    }

    private String normalizeRole(String roleCode) {
        String normalized = normalizeRequired(roleCode, "El rol es obligatorio.").toUpperCase(Locale.ROOT);
        if (!EMPLOYEE_ROLES.contains(normalized)) {
            throw new IllegalArgumentException("Elegí Cajero, Supervisor, Vendedor o Depósito.");
        }
        return normalized;
    }

    private String normalizeQuickPin(String quickPin) {
        if (quickPin == null || quickPin.trim().isEmpty()) {
            return null;
        }

        String normalized = quickPin.trim();
        if (!normalized.matches("\\d{4}")) {
            throw new IllegalArgumentException("El PIN debe tener exactamente 4 digitos.");
        }
        return normalized;
    }

    private String normalizeRequired(String value, String message) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException(message);
        }
        return value.trim();
    }

    private UserAdminResponse toResponse(User user) {
        return new UserAdminResponse(
                user.getId(),
                user.getCedula(),
                user.getFullName(),
                user.getQuickPin() != null,
                user.getRoleCode(),
                user.getStatus());
    }
}

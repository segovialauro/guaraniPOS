package com.guarani.pos.auth.dto;

public record UserAdminResponse(
        Long id,
        String cedula,
        String fullName,
        boolean hasQuickPin,
        String roleCode,
        String status
) {
}

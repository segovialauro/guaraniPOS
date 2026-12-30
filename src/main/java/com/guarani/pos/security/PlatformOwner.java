package com.guarani.pos.security;

import com.guarani.pos.shared.exception.ForbiddenOperationException;

public final class PlatformOwner {
    private PlatformOwner() {}

    public static void require(String role, String tenant) {
        if (!"SUPER_ADMIN".equals(role) || !"principal".equalsIgnoreCase(tenant)) {
            throw new ForbiddenOperationException("Solo el superadministrador puede gestionar clientes y cobros.");
        }
    }
}

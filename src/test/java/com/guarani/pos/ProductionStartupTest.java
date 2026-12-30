package com.guarani.pos;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@AutoConfigureMockMvc
@ActiveProfiles("prod")
class ProductionStartupTest extends PostgresTestBase {
    private static final String PASSWORD = UUID.randomUUID().toString();

    @DynamicPropertySource
    static void secrets(DynamicPropertyRegistry properties) {
        String jwt = UUID.randomUUID().toString() + UUID.randomUUID();
        properties.add("APP_JWT_SECRET", () -> jwt);
        properties.add("APP_CORS_ALLOWED_ORIGIN_PATTERNS", () -> "https://guarani-pos-frontend.onrender.com");
        properties.add("APP_INITIAL_ADMIN_PASSWORD", () -> PASSWORD);
    }

    @Test
    void bootsAndAuthenticatesOnFreshSchema(@Autowired MockMvc http) throws Exception {
        http.perform(get("/api/health")).andExpect(status().isOk());
        var login = http.perform(post("/api/auth/login").contentType("application/json").content("""
                {"tenantCode":"principal","cedula":"1000001","password":"%s"}
                """.formatted(PASSWORD))).andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("SUPER_ADMIN")).andReturn();
        String token = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(login.getResponse().getContentAsString()).get("token").asText();
        http.perform(get("/api/admin/clientes").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
        for (String url : new String[]{"/api/usuarios", "/api/config/mi-empresa", "/api/config/billing"}) {
            http.perform(get(url).header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        }
        http.perform(get("/api/auth/me/permissions").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("CAJA_ABRIR")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("VENTA_CREAR")));
        http.perform(get("/api/admin/clientes/pagos").param("month", "2026-12")
                .header("Authorization", "Bearer " + token)).andExpect(status().isOk())
                .andExpect(content().json("[]"));
        http.perform(get("/api/admin/clientes/pagos/estimaciones").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
    }
}

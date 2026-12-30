package com.guarani.pos;

import com.guarani.pos.auth.dto.*;
import com.guarani.pos.auth.service.*;
import com.guarani.pos.company.dto.*;
import com.guarani.pos.company.service.ClientOnboardingService;
import com.guarani.pos.company.service.SubscriptionPayments;
import com.guarani.pos.shared.exception.ForbiddenOperationException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@AutoConfigureMockMvc
class AccessTest extends PostgresTestBase {
    @Autowired JdbcTemplate db;
    @Autowired AuthService auth;
    @Autowired UserAdminService users;
    @Autowired ClientOnboardingService companies;
    @Autowired MockMvc http;
    @Autowired SubscriptionPayments payments;

    @Test
    void paymentWithoutExtensionAndCalendarRenewal() {
        String role = "SUPER_ADMIN";
        long id = company("calendar");
        var today = LocalDate.now(java.time.ZoneId.of("America/Asuncion"));
        var due = LocalDate.of(today.getYear() + 1, 1, 31);
        db.update("update empresa set licencia_vencimiento=? where id=?", due, id);
        db.update("update suscripcion_empresa set end_date=? where company_id=?", due, id);
        var cash = new SubscriptionPayments.Request(UUID.randomUUID(), today, 40000L,
                SubscriptionPayments.Method.EFECTIVO, "cash001", 0, due, "BASIC");
        assertThat(payments.record(role, "principal", 1, id, cash).newDueDate()).isEqualTo(due);
        assertThat(companies.getLicenseHistory(role, "principal", id)).isEmpty();
        var renewal = new SubscriptionPayments.Request(UUID.randomUUID(), today, 120000L,
                SubscriptionPayments.Method.QR, "ref002", 1, due, "BASIC");
        var next = payments.record(role, "principal", 1, id, renewal).newDueDate();
        assertThat(next).isEqualTo(YearMonth.of(due.getYear(), 2).atEndOfMonth());
        assertThat(db.queryForObject("select end_date from suscripcion_empresa where company_id=?",
                java.time.LocalDate.class, id)).isEqualTo(next);
        assertThat(payments.estimates(role, "principal")).contains(new SubscriptionPayments.Estimate(id, "BASIC", 120000));
        var stale = new SubscriptionPayments.Request(UUID.randomUUID(), today, 120000L,
                SubscriptionPayments.Method.QR, "ref003", 1, due, "BASIC");
        assertThatThrownBy(() -> payments.record(role, "principal", 1, id, stale))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(payments.list(role, "principal", null, id)).hasSize(2);
    }

    @Test
    void paidRenewalsAreAtomicAndRestricted() {
        String role = "SUPER_ADMIN";
        long id = company("renewal");
        var today = LocalDate.now(java.time.ZoneId.of("America/Asuncion"));
        var expired = today.minusDays(10);
        db.update("update empresa set licencia_vencimiento=? where id=?", expired, id);
        var req = new SubscriptionPayments.Request(UUID.randomUUID(), today, 120000L,
                SubscriptionPayments.Method.QR, "ref001", 1, expired, "BASIC");
        assertThatThrownBy(() -> payments.record(role, "renewal", 1, id, req))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThatThrownBy(() -> payments.list("CAJERO", "principal", null, id))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThatThrownBy(() -> payments.record(role, "principal", 1, 1, req))
                .isInstanceOf(IllegalArgumentException.class);
        companies.suspendClient(role, "principal", id);
        var result = payments.record(role, "principal", 1, id, req);
        assertThat(result.newDueDate()).isEqualTo(today.plusMonths(1));
        assertThat(payments.record(role, "principal", 1, id, req)).isEqualTo(result);
        assertThat(payments.list(role, "principal", null, id)).containsExactly(result);
        assertThat(payments.list(role, "principal", YearMonth.from(today), null)).contains(result);
        var duplicate = new SubscriptionPayments.Request(UUID.randomUUID(), today, 120000L,
                SubscriptionPayments.Method.QR, "REF001", 1, result.newDueDate(), "BASIC");
        assertThatThrownBy(() -> payments.record(role, "principal", 1, id, duplicate))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(companies.getLicenseHistory(role, "principal", id)).hasSize(1);
        assertThat(db.queryForObject("select estado from empresa where id=?", String.class, id)).isEqualTo("SUSPENDIDA");
    }

    long company(String code) {
        return companies.create("SUPER_ADMIN", "principal", new ClientOnboardingRequest(
                code, code, null, "BASIC", "100", "Administrador", "Temporary42")).companyId();
    }

    UserAdminResponse cashier(long company) {
        return users.create(company, new UserAdminRequest("200", "Cajero", "Password42", "0256", "CAJERO", true));
    }

    String token(String tenant) {
        return "Bearer " + auth.quickPin(new QuickPinRequest(tenant, "0256"), "local").token();
    }

    @Test
    void onlyOwnerCanManageSaas() {
        assertThatThrownBy(() -> companies.findAll("ADMIN_EMPRESA", "principal"))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThatThrownBy(() -> payments.estimates("ADMIN_EMPRESA", "principal"))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThatThrownBy(() -> companies.findAll("SUPER_ADMIN", "otro"))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThatThrownBy(() -> users.create(1L, new UserAdminRequest(
                "900", "Otro", "Password42", null, "SUPER_ADMIN", true)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> users.changeStatus(1L, 1L, false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void customerSearchAndPinIsolation() throws Exception {
        long first = company("first");
        long second = company("second");
        var employee = cashier(first);
        cashier(second);
        assertThat(employee.hasQuickPin()).isTrue();
        assertThat(db.queryForObject("select count(distinct quick_pin) from usuario where empresa_id in (?, ?) and length(quick_pin)=64",
                Integer.class, first, second)).isEqualTo(2);
        assertThatThrownBy(() -> users.changeStatus(second, employee.id(), false)).isInstanceOf(IllegalArgumentException.class);
        db.update("insert into cliente(empresa_id,nombre,documento) values (?, 'Juan Perez','1234567'),(?, 'Juan Otro','1234567')", first, second);
        String bearer = token("first");
        for (String url : new String[]{"/api/usuarios", "/api/config/billing"}) {
            http.perform(get(url).header("Authorization", bearer)).andExpect(status().isForbidden());
        }
        for (String query : new String[]{"jUaN", "1234"}) {
            http.perform(get("/api/clientes").param("q", query).header("Authorization", bearer))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                    .andExpect(jsonPath("$[0].nombre").value("Juan Perez"))
                    .andExpect(jsonPath("$[0].documento").value("1234567"));
        }
        http.perform(get("/api/clientes").header("Authorization", token("second")))
                .andExpect(jsonPath("$[0].nombre").value("Juan Otro"));
        assertThatThrownBy(() -> users.create(first, new UserAdminRequest("300", "Test", "Password42", null, "CAJERO", true)))
                .hasMessageContaining("plan");
        users.changeStatus(first, employee.id(), false);
        users.changeStatus(first, employee.id(), true);
        http.perform(get("/api/clientes").header("Authorization", bearer)).andExpect(status().isUnauthorized());
    }

    @Test
    void failedPinBlockedAndAudited() {
        cashier(company("blocked"));
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> auth.quickPin(new QuickPinRequest("blocked", "1111"), "local"))
                    .hasMessageContaining("PIN invalido");
        }
        assertThatThrownBy(() -> token("blocked")).hasMessageContaining("Demasiados");
        assertThat(db.queryForObject("select count(*) from seguridad_autenticacion_evento where event_type='ACCESS_BLOCKED' and lower(tenant_code)='blocked'", Integer.class)).isEqualTo(1);
    }

    @Test
    void companyProfileIsScopedAndPreservesBilling() throws Exception {
        long id = company("profile");
        long other = company("unrelated");
        cashier(id);
        String path = "/api/config/mi-empresa";
        String employee = token("profile");
        http.perform(get(path).header("Authorization", employee)).andExpect(status().isForbidden());
        http.perform(put(path).header("Authorization", employee).contentType("application/json")
                .content("{\"name\":\"Blocked\"}")).andExpect(status().isForbidden());
        var login = auth.login(new LoginRequest("profile", "100", "Temporary42"), "local");
        String response = http.perform(post("/api/auth/change-temporary-password")
                .header("Authorization", "Bearer " + login.token()).contentType("application/json")
                .content("{\"newPassword\":\"ChangedProfile42\"}")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String admin = "Bearer " + new com.fasterxml.jackson.databind.ObjectMapper().readTree(response).get("token").asText();
        http.perform(get("/api/admin/clientes").header("Authorization", admin)).andExpect(status().isForbidden());
        http.perform(get("/api/admin/clientes/pagos/estimaciones").header("Authorization", admin))
                .andExpect(status().isForbidden());
        http.perform(put(path).header("Authorization", admin).contentType("application/json").content("""
                {"companyId":%d,"code":"principal","name":" Libreria ","ruc":"123123-1","legalName":"Libros SA",
                 "email":"admin@example.com","address":"Centro","phone":"0981000000","planCode":"PREMIUM"}
                """.formatted(other))).andExpect(status().isOk()).andExpect(jsonPath("$.code").value("profile"))
                .andExpect(jsonPath("$.name").value("Libreria"));
        http.perform(get(path).header("Authorization", admin)).andExpect(jsonPath("$.email").value("admin@example.com"));
        http.perform(get("/api/config/billing").header("Authorization", admin))
                .andExpect(jsonPath("$.commercialName").value("Libreria")).andExpect(jsonPath("$.ruc").value("123123-1"));
        assertThat(db.queryForObject("select nombre from empresa where id=?", String.class, other)).isEqualTo("unrelated");
        var summary = companies.findAll("SUPER_ADMIN", "principal").stream()
                .filter(c -> c.companyId() == id).findFirst().orElseThrow();
        assertThat(summary.ruc()).isEqualTo("123123-1");
        assertThat(summary.planCode()).isEqualTo("BASIC");
        db.update("insert into configuracion_facturacion(empresa_id,document_type,ruc) values(?, 'INTERNO','original')", id);
        http.perform(put(path).header("Authorization", admin).contentType("application/json")
                .content("{\"name\":\"Nueva\",\"ruc\":\"\"}")).andExpect(status().isOk());
        http.perform(get("/api/config/billing").header("Authorization", admin)).andExpect(jsonPath("$.ruc").value("original"));
        http.perform(put(path).header("Authorization", admin).contentType("application/json")
                .content("{\"name\":\"Nueva\",\"logoDataUrl\":\"invalid\"}")).andExpect(status().isBadRequest());
    }

    @Test
    void temporaryPasswordAndReset() throws Exception {
        long id = company("change");
        var login = auth.login(new LoginRequest("change", "100", "Temporary42"), "local");
        String old = "Bearer " + login.token();
        http.perform(get("/api/usuarios").header("Authorization", old)).andExpect(status().isForbidden());
        String response = http.perform(post("/api/auth/change-temporary-password")
                        .header("Authorization", old).contentType("application/json")
                        .content("{\"newPassword\":\"Different42\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mustChangePassword").value(false))
                .andReturn().getResponse().getContentAsString();
        String currentToken = new com.fasterxml.jackson.databind.ObjectMapper().readTree(response).get("token").asText();
        http.perform(get("/api/usuarios").header("Authorization", old)).andExpect(status().isUnauthorized());
        cashier(id);
        String bearer = "Bearer " + currentToken;
        http.perform(get("/api/usuarios").header("Authorization", bearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$[1].hasQuickPin").value(true))
                .andExpect(jsonPath("$[1].quickPin").doesNotExist());
        companies.resetAdminPassword("SUPER_ADMIN", "principal", id, new ClientAdminPasswordResetRequest("Another42"));
        http.perform(get("/api/usuarios").header("Authorization", bearer)).andExpect(status().isUnauthorized());
    }

    @Test
    void suspendedSubscriptionAndExpiredLicense() throws Exception {
        long id = company("expired");
        cashier(id);
        String bearer = token("expired");
        db.update("update suscripcion_empresa set status='SUSPENDED' where company_id=?", id);
        assertThatThrownBy(() -> token("expired")).isInstanceOf(IllegalStateException.class);
        http.perform(get("/api/clientes").header("Authorization", bearer)).andExpect(status().isForbidden());
        db.update("update suscripcion_empresa set status='ACTIVE' where company_id=?", id);
        db.update("update empresa set licencia_vencimiento=current_date-1 where id=?", id);
        assertThatThrownBy(() -> token("expired")).hasMessageContaining("vencida");
        http.perform(get("/api/clientes").header("Authorization", bearer)).andExpect(status().isForbidden());
    }
}

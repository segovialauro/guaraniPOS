package com.guarani.pos.customer.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.assertj.core.api.Assertions.assertThat;

class DnitServiceTest {
    private final DnitService service = new DnitService(
            new MockEnvironment().withProperty("DNIT_API_KEY_1", "dummy"), new ObjectMapper());

    @Test
    void validatesBeforeRequestAndDoesNotReuseAnotherCompanyKey() {
        assertThat(DnitService.checkDigit("1234567")).isEqualTo(9);
        assertThat(DnitService.checkDigit("121")).isZero();
        assertThat(service.lookup(1L, "1.234.567-0").mensaje()).contains("verificador");
        assertThat(service.lookup(2L, "1.234.567-9").mensaje()).contains("configurada");
        assertThat(service.lookup(1L, "Juan").mensaje()).contains("RUC");
    }

    @Test
    void onlyReturnsValidatedData() throws Exception {
        String valid = """
                {"codigo":"VALIDO","estado":"VALIDO","contribuyente":{"razonSocial":"Prueba","estado":"ACTIVO"}}
                """;
        assertThat(service.parse(valid.getBytes(), "1234567-9"))
                .isEqualTo(new DnitService.Result("Prueba", "1234567-9", "ACTIVO", null));
        assertThat(service.parse("{\"codigo\":\"INVALIDO\"}".getBytes(), "1234567-9").nombre()).isNull();
        assertThat(service.parse("{\"codigo\":\"ap001\"}".getBytes(), "1234567-9").mensaje()).contains("cupo");
    }
}

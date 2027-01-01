package com.guarani.pos.customer.service;

import tools.jackson.databind.ObjectMapper;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

@Service
public class DnitService {
    private static final String ENDPOINT = "https://servicios.set.gov.py/EsetApiWS/ApiWS/consultaRuc";
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final Environment environment;
    private final ObjectMapper mapper;
    private final Map<Long, Integer> requests = new HashMap<>();
    private long minute;

    public DnitService(Environment environment, ObjectMapper mapper) {
        this.environment = environment;
        this.mapper = mapper;
    }

    public record Result(String nombre, String ruc, String estado, String mensaje) {
        static Result error(String message) { return new Result(null, null, null, message); }
    }

    public Result lookup(Long companyId, String input) {
        String number = input.replace(".", "").replace(" ", "");
        if (!number.matches("[0-9]{3,8}(-[0-9])?")) {
            return Result.error("Ingresá el número de RUC sin DV o con guion y DV.");
        }
        String base = number.split("-")[0];
        int dv = checkDigit(base);
        String ruc = base + "-" + dv;
        if (number.contains("-") && !number.equals(ruc)) {
            return Result.error("El dígito verificador no coincide. Revisá el RUC.");
        }
        String key = environment.getProperty("DNIT_API_KEY_" + companyId);
        if (key == null || key.isBlank()) {
            return Result.error("La consulta DNIT no está configurada para esta empresa. Podés usar + Nuevo.");
        }
        if (!allow(companyId)) return Result.error("Demasiadas consultas. Esperá un minuto.");

        // La API requiere la clave en la URL. No registrar la petición ni propagar sus excepciones.
        var request = HttpRequest.newBuilder(URI.create(ENDPOINT + "?apiKey="
                        + URLEncoder.encode(key.trim(), StandardCharsets.UTF_8) + "&ruc=" + base + "&dv=" + dv))
                .timeout(Duration.ofSeconds(7)).header("Accept", "application/json").GET().build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() == 200) return parse(response.body(), ruc);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (IOException | tools.jackson.core.JacksonException ex) {
            return unavailable();
        }
        return unavailable();
    }

    private synchronized boolean allow(Long companyId) {
        long now = System.currentTimeMillis() / 60000;
        if (now != minute) {
            minute = now;
            requests.clear();
        }
        return requests.merge(companyId, 1, Integer::sum) <= 20;
    }

    static int checkDigit(String base) {
        int sum = 0;
        for (int i = 0; i < base.length(); i++) {
            sum += (base.charAt(i) - '0') * (base.length() + 1 - i);
        }
        int remainder = sum % 11;
        return remainder < 2 ? 0 : 11 - remainder;
    }

    Result parse(byte[] body, String ruc) throws IOException {
        var json = mapper.readTree(body);
        String code = json.path("codigo").asText();
        if ("INVALIDO".equals(code)) return Result.error("La DNIT no validó el RUC. Revisá el número o usá + Nuevo.");
        if (code.startsWith("ap")) return Result.error("Revisá la suscripción, clave y cupo de consultas DNIT.");
        var taxpayer = json.path("contribuyente");
        String name = taxpayer.path("razonSocial").asText("").trim();
        if (!"VALIDO".equals(code) || !"VALIDO".equals(json.path("estado").asText()) || name.isBlank()) {
            return unavailable();
        }
        return new Result(name, ruc, taxpayer.path("estado").asText("Sin estado"), null);
    }

    private Result unavailable() {
        return Result.error("No se pudo consultar la DNIT. Reintentá o registrá el cliente con + Nuevo.");
    }
}

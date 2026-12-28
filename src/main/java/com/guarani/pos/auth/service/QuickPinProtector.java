package com.guarani.pos.auth.service;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class QuickPinProtector {
    private final SecretKeySpec key;

    public QuickPinProtector(@Value("${app.pin.secret:${app.jwt.secret}}") String secret) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            throw new IllegalArgumentException("La clave de PIN debe tener al menos 32 bytes.");
        }
        key = new SecretKeySpec(bytes, "HmacSHA256");
    }

    // The company is part of the lookup key. PINs are unique only within that company.
    public String protect(Long companyId, String pin) {
        if (pin == null) return null;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            String value = "pos:quick-pin:" + companyId + ":" + pin;
            return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("No se pudo proteger el PIN.", ex);
        }
    }
}

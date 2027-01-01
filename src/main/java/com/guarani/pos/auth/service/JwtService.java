package com.guarani.pos.auth.service;

import com.guarani.pos.auth.model.User;
import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTVerifier;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.interfaces.DecodedJWT;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.guarani.pos.tenant.TenantResolution;

@Service
public class JwtService {

    private final Algorithm algorithm;
    private final JWTVerifier verifier;
    private final long expirationMinutes;

    public JwtService(@Value("${app.jwt.secret}") String secret,
                      @Value("${app.jwt.expiration-minutes}") long expirationMinutes) {
        byte[] key = secret.getBytes(StandardCharsets.UTF_8);
        if (key.length < 32 || secret.isBlank() || expirationMinutes < 1) {
            throw new IllegalArgumentException("Configuración JWT inválida: clave de al menos 32 bytes y duración positiva.");
        }
        // Match the previous JJWT signing policy, never the token's algorithm header.
        algorithm = key.length >= 64 ? Algorithm.HMAC512(key)
                : key.length >= 48 ? Algorithm.HMAC384(key) : Algorithm.HMAC256(key);
        this.expirationMinutes = expirationMinutes;
        verifier = JWT.require(algorithm).withClaimPresence("exp").withClaimPresence("iat").build();
    }

    public String generateToken(User user, TenantResolution tenantResolution) {
        Instant now = Instant.now();

        return JWT.create()
                .withSubject(user.getCedula())
                .withClaim("userId", user.getId())
                .withClaim("companyId", user.getCompany().getId())
                .withClaim("tenant", user.getCompany().getCode())
                .withClaim("tenantDatasourceKey", tenantResolution.datasourceKey())
                .withClaim("tenantDatabaseMode", tenantResolution.databaseMode().name())
                .withClaim("sessionVersion", user.getSessionVersion())
                .withClaim("role", user.getRoleCode())
                .withIssuedAt(now)
                .withExpiresAt(now.plus(expirationMinutes, ChronoUnit.MINUTES))
                .sign(algorithm);
    }

    public DecodedJWT extractAllClaims(String token) {
        DecodedJWT jwt = verifier.verify(token);
        if (jwt.getExpiresAt() == null || jwt.getIssuedAt() == null) {
            throw new IllegalArgumentException("Token sin fechas válidas");
        }
        return jwt;
    }
}

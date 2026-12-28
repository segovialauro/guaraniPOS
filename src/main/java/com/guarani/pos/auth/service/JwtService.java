package com.guarani.pos.auth.service;

import com.guarani.pos.auth.model.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;

import com.guarani.pos.tenant.TenantResolution;

@Service
public class JwtService {

    @Value("${app.jwt.secret}")
    private String secret;

    @Value("${app.jwt.expiration-minutes}")
    private long expirationMinutes;

    public String generateToken(User user, TenantResolution tenantResolution) {
        Instant now = Instant.now();

        return Jwts.builder()
                .subject(user.getCedula())
                .claim("userId", user.getId())
                .claim("companyId", user.getCompany().getId())
                .claim("tenant", user.getCompany().getCode())
                .claim("tenantDatasourceKey", tenantResolution.datasourceKey())
                .claim("tenantDatabaseMode", tenantResolution.databaseMode().name())
                .claim("sessionVersion", user.getSessionVersion())
                .claim("role", user.getRoleCode())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(expirationMinutes, ChronoUnit.MINUTES)))
                .signWith(getSigningKey())
                .compact();
    }

    public Claims extractAllClaims(String token) {
        return Jwts.parser()
                .verifyWith(getSigningKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    private SecretKey getSigningKey() {
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }
}

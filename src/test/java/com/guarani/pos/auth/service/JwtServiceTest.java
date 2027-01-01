package com.guarani.pos.auth.service;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTVerificationException;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.*;

class JwtServiceTest {
    // Synthetic fixtures generated with JJWT 0.13.0 and test-only keys.
    @ParameterizedTest
    @CsvSource({
        "32,eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJkZW1vIiwiY29tcGFueUlkIjoxLCJpYXQiOjE3MDAwMDAwMDAsImV4cCI6NDEwMjQ0NDgwMH0.hmD37ZU8W1U0m-WpPM1uS_myjjpwo3cBYvGPExycvws",
        "48,eyJhbGciOiJIUzM4NCJ9.eyJzdWIiOiJkZW1vIiwiY29tcGFueUlkIjoxLCJpYXQiOjE3MDAwMDAwMDAsImV4cCI6NDEwMjQ0NDgwMH0.qZc9ZacAxxKpjIwG-8I9dTq7R9eIcqNEizWBvK6RHzsQkAfYboOUwJd-aHHVX5Mh",
        "64,eyJhbGciOiJIUzUxMiJ9.eyJzdWIiOiJkZW1vIiwiY29tcGFueUlkIjoxLCJpYXQiOjE3MDAwMDAwMDAsImV4cCI6NDEwMjQ0NDgwMH0.sNMsLxPBUF4b7QcqwYX6fUjiL5eamA0L4ndwoMY5mIA4YHzXlzoGnnb4x1DpmAyGMipVczWCunkQStw3VWBflw"
    })
    void readsExistingSignatures(int bytes, String token) {
        var jwt = new JwtService("t".repeat(bytes), 30).extractAllClaims(token);
        assertThat(jwt.getSubject()).isEqualTo("demo");
        assertThat(jwt.getClaim("companyId").asLong()).isEqualTo(1L);
    }

    @Test
    void rejectsExpiredMissingExpiryAndWrongSignature() {
        var key = "a".repeat(32);
        var service = new JwtService(key, 30);
        var issued = Instant.now().minusSeconds(300);
        var signer = Algorithm.HMAC256(key);
        var expired = JWT.create().withIssuedAt(issued).withExpiresAt(issued.plusSeconds(60)).sign(signer);
        var missing = JWT.create().withIssuedAt(issued).sign(signer);
        var wrong = JWT.create().withIssuedAt(issued).withExpiresAt(Instant.now().plusSeconds(60))
                .sign(Algorithm.HMAC256("b".repeat(32)));
        for (String token : new String[]{expired, missing, wrong}) {
            assertThatThrownBy(() -> service.extractAllClaims(token)).isInstanceOf(JWTVerificationException.class);
        }
    }

    @Test
    void rejectsWeakConfigurationAtStartup() {
        assertThatThrownBy(() -> new JwtService("short", 30)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new JwtService("t".repeat(32), 0)).isInstanceOf(IllegalArgumentException.class);
    }
}

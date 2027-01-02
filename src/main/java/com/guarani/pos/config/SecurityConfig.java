package com.guarani.pos.config;

import com.guarani.pos.security.JwtAuthenticationFilter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.*;

import java.util.List;
import java.util.Arrays;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final List<String> allowedOriginPatterns;

    public SecurityConfig(
            JwtAuthenticationFilter jwtAuthenticationFilter,
            @Value("${app.cors.allowed-origin-patterns:http://localhost:*,http://127.0.0.1:*}") String allowedOriginPatterns
    ) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.allowedOriginPatterns = Arrays.stream(allowedOriginPatterns.split(","))
                .map(String::trim)
                .filter(value -> !value.isBlank())
                .toList();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http.csrf(csrf -> csrf.disable())
                .cors(Customizer.withDefaults())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/auth/login", "/api/auth/quick-pin", "/api/health", "/api/public/**").permitAll()
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                .requestMatchers("/api/auditoria", "/api/auditoria/**").hasAnyRole("ADMIN_EMPRESA","SUPER_ADMIN")
                .requestMatchers("/api/tesoreria", "/api/tesoreria/**").hasAnyRole("ADMIN_EMPRESA","SUPER_ADMIN")
                .requestMatchers("/api/dashboard/finanzas", "/api/dashboard/finanzas/**").hasAnyRole("ADMIN_EMPRESA","SUPER_ADMIN")
                .requestMatchers("/api/cobranzas/*/refinanciar").hasAnyRole("ADMIN_EMPRESA","SUPER_ADMIN")
                .requestMatchers(HttpMethod.PUT, "/api/pagares/credito/*").hasAnyRole("ADMIN_EMPRESA","SUPER_ADMIN")
                .requestMatchers(HttpMethod.POST, "/api/pagares").hasAnyRole("ADMIN_EMPRESA","SUPER_ADMIN")
                        .requestMatchers("/api/compras/reposicion", "/api/compras/precios/**").hasAnyRole("SUPERVISOR", "ADMIN_EMPRESA", "SUPER_ADMIN")
                        .requestMatchers("/api/comisiones", "/api/comisiones/**").hasAnyRole("ADMIN_EMPRESA", "SUPER_ADMIN")
                        .requestMatchers("/api/admin/clientes", "/api/admin/clientes/**").hasRole("SUPER_ADMIN")
                        .requestMatchers("/api/config/billing", "/api/config/mi-empresa", "/api/dashboard/setup",
                                "/api/productos/importar-excel/**", "/api/productos/plantilla-excel",
                                "/api/usuarios", "/api/usuarios/**").hasAnyRole("ADMIN_EMPRESA", "SUPER_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/auth/me/permissions", "/api/inventario/productos",
                                "/api/inventario/resumen", "/api/inventario/movimientos").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/auth/change-temporary-password").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/inventario/conteos").hasAnyRole("DEPOSITO","ADMIN_EMPRESA","SUPER_ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/inventario/conteos").hasRole("DEPOSITO")
                        .requestMatchers("/api/inventario/conteos/**").hasAnyRole("ADMIN_EMPRESA","SUPER_ADMIN")
                        .requestMatchers("/api/deposito/**").hasRole("DEPOSITO")
                        .requestMatchers(HttpMethod.POST, "/api/presupuestos/*/enviar").hasRole("VENDEDOR")
                        .requestMatchers(HttpMethod.POST, "/api/presupuestos/*/retirar/*", "/api/clientes", "/api/presupuestos")
                                .hasAnyRole("VENDEDOR", "CAJERO", "SUPERVISOR", "ADMIN_EMPRESA", "SUPER_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/presupuestos/caja", "/api/productos/catalogo",
                                "/api/clientes", "/api/presupuestos", "/api/common/parameters")
                                .hasAnyRole("VENDEDOR", "CAJERO", "SUPERVISOR", "ADMIN_EMPRESA", "SUPER_ADMIN")
                        .anyRequest().hasAnyRole("CAJERO", "SUPERVISOR", "ADMIN_EMPRESA", "SUPER_ADMIN"));

        http.addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOriginPatterns(allowedOriginPatterns);
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept", "Origin"));
        configuration.setAllowCredentials(true);
        configuration.setExposedHeaders(List.of("Authorization"));

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
   
}

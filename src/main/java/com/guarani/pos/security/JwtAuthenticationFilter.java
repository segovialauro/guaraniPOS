package com.guarani.pos.security;

import java.io.IOException;
import java.util.List;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.guarani.pos.auth.service.JwtService;

import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import com.guarani.pos.tenant.TenantDataSourceContext;
import java.nio.charset.StandardCharsets;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final CompanyAccessGuardService companyAccessGuardService;

    public JwtAuthenticationFilter(JwtService jwtService, CompanyAccessGuardService companyAccessGuardService) {
        this.jwtService = jwtService;
        this.companyAccessGuardService = companyAccessGuardService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {

        String path = request.getServletPath();
        if (path.isEmpty()) path = request.getRequestURI().substring(request.getContextPath().length());
        if ("/api/auth/login".equals(path) || "/api/auth/quick-pin".equals(path)) {
            filterChain.doFilter(request, response);
            return;
        }
        String authHeader = request.getHeader("Authorization");

        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            filterChain.doFilter(request, response);
            return;
        }

        String token = authHeader.substring(7);

        try {
            Claims claims = jwtService.extractAllClaims(token);
            Long userId = ((Number) claims.get("userId")).longValue();
            Long companyId = ((Number) claims.get("companyId")).longValue();
            String tenantCode = claims.get("tenant", String.class);
            String datasourceKey = claims.get("tenantDatasourceKey", String.class);
            String databaseMode = claims.get("tenantDatabaseMode", String.class);
            String cedula = claims.getSubject();
            String role = claims.get("role", String.class);

            JwtUserDetails jwtUserDetails = new JwtUserDetails(
                    userId,
                    companyId,
                    tenantCode,
                    datasourceKey,
                    databaseMode,
                    cedula,
                    role
            );
            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(
                            cedula,
                            null,
                            List.of(new SimpleGrantedAuthority("ROLE_" + role))
                    );

            long version = ((Number) claims.get("sessionVersion")).longValue();
            TenantDataSourceContext.setCurrentDatasourceKey(datasourceKey);
            companyAccessGuardService.validateSession(jwtUserDetails, version,
                    "POST".equals(request.getMethod()) && "/api/auth/change-temporary-password".equals(path));
            authentication.setDetails(jwtUserDetails);
            SecurityContextHolder.getContext().setAuthentication(authentication);
        } catch (IllegalStateException ex) {
            SecurityContextHolder.clearContext();
            TenantDataSourceContext.clear();
            writeAccessDenied(response, "Acceso restringido. Verifique su empresa, licencia o contraseña temporal.");
            return;
        } catch (RuntimeException ex) {
            SecurityContextHolder.clearContext();
            TenantDataSourceContext.clear();
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }
        try {
            filterChain.doFilter(request, response);
        } finally {
            TenantDataSourceContext.clear();
        }
    }

    private void writeAccessDenied(HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType("application/json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        String safeMessage = message == null || message.isBlank()
                ? "Acceso denegado por politica de licencia o suscripcion."
                : message.replace("\"", "\\\"");
        response.getWriter().write("{\"error\":\"FORBIDDEN\",\"message\":\"" + safeMessage + "\"}");
    }
}

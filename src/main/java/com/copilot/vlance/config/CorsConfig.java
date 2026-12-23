package com.copilot.vlance.config;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

/**
 * Configures CORS (including Chrome Private Network Access preflight header for HTTPS->localhost dev)
 * for the standalone React Control Plane calling the Spring Boot backend.
 * Runs ahead of {@link AdminAuthFilter} so browser OPTIONS preflight requests succeed cleanly.
 */
@Configuration
public class CorsConfig {

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public Filter privateNetworkAccessFilter() {
        return (ServletRequest req, ServletResponse res, FilterChain chain) -> {
            if (req instanceof HttpServletRequest httpReq && res instanceof HttpServletResponse httpRes) {
                if ("true".equalsIgnoreCase(httpReq.getHeader("Access-Control-Request-Private-Network"))) {
                    httpRes.setHeader("Access-Control-Allow-Private-Network", "true");
                }
            }
            chain.doFilter(req, res);
        };
    }

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 1)
    public CorsFilter corsFilter(
            @Value("${copilot.cors.allowed-origins:${CORS_ALLOWED_ORIGINS:http://localhost:3000,http://localhost:5173,https://vlance-copilot-frontend.vercel.app}}")
            String allowedOriginsRaw) {

        List<String> originPatterns = new java.util.ArrayList<>(Arrays.stream(allowedOriginsRaw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList());
        originPatterns.add("chrome-extension://*");
        originPatterns.add("edge-extension://*");

        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(originPatterns);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of(
                "Authorization",
                "Content-Type",
                "Accept",
                "Origin",
                "X-Admin-Key",
                "X-Tenant-Id",
                "X-Admin-Role",
                "X-CSRF-Token"
        ));
        config.setExposedHeaders(List.of("Content-Disposition"));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", config);
        source.registerCorsConfiguration("/actuator/health", config);
        return new CorsFilter(source);
    }
}

package com.copilot.vlance.config;

import com.copilot.vlance.domain.TenantRole;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Set;

/**
 * Protects `/api/admin/**` and `/ui/**` endpoints using environment-configured HTTP Basic Auth
 * or `X-Admin-Key` header, plus double-submit CSRF token validation for browser UI mutations.
 * Never exposes secrets, tokens, or credentials in responses.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class AdminAuthFilter extends OncePerRequestFilter {

    public static final String ATTR_ADMIN_ACTOR = "adminActor";
    public static final String ATTR_ADMIN_ROLE = "adminRole";
    public static final String ATTR_CSRF_TOKEN = "csrfToken";
    public static final String CSRF_COOKIE_NAME = "XSRF-TOKEN";
    public static final String CSRF_HEADER_NAME = "X-CSRF-Token";

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final CopilotProperties properties;

    public AdminAuthFilter(CopilotProperties properties) {
        this.properties = properties;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path == null || (!path.startsWith("/api/admin/") && !path.startsWith("/ui/") && !"/ui".equals(path));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        Long tenantId = parseTenantHeader(request.getHeader("X-Tenant-Id"));
        TenantContext.setTenantId(tenantId);
        try {
            if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
                filterChain.doFilter(request, response);
                return;
            }
            CopilotProperties.Admin cfg = properties.getAdmin();
            if (!cfg.isAuthEnabled()) {
                request.setAttribute(ATTR_ADMIN_ACTOR, "local-admin");
                filterChain.doFilter(request, response);
                return;
            }

            // 1. Check X-Admin-Key header (primary OR previous key for zero-downtime dual-key rotation)
            String apiKeyHeader = request.getHeader("X-Admin-Key");
            boolean primaryMatch = cfg.getApiKey() != null && !cfg.getApiKey().isBlank()
                    && apiKeyHeader != null && constantTimeEquals(cfg.getApiKey(), apiKeyHeader);
            boolean previousMatch = cfg.getApiKeyPrevious() != null && !cfg.getApiKeyPrevious().isBlank()
                    && apiKeyHeader != null && constantTimeEquals(cfg.getApiKeyPrevious(), apiKeyHeader);
            if (primaryMatch || previousMatch) {
                request.setAttribute(ATTR_ADMIN_ACTOR, primaryMatch ? "api-key-admin" : "api-key-admin-prev");
                if (!enforceRbac(request, response)) return;
                if (!verifyCsrfIfCookiePresent(request, response)) return;
                ensureCsrfTokenForUi(request, response);
                filterChain.doFilter(request, response);
                return;
            }

            // 2. Check HTTP Basic Auth
            String authHeader = request.getHeader("Authorization");
            if (authHeader != null && authHeader.startsWith("Basic ")) {
                try {
                    byte[] decoded = Base64.getDecoder().decode(authHeader.substring(6).trim());
                    String pair = new String(decoded, StandardCharsets.UTF_8);
                    int colon = pair.indexOf(':');
                    if (colon > 0) {
                        String user = pair.substring(0, colon);
                        String pass = pair.substring(colon + 1);
                        if (constantTimeEquals(cfg.getUsername(), user) && constantTimeEquals(cfg.getPassword(), pass)) {
                            request.setAttribute(ATTR_ADMIN_ACTOR, user);
                            if (!enforceRbac(request, response)) return;
                            if (!verifyCsrfIfCookiePresent(request, response)) return;
                            ensureCsrfTokenForUi(request, response);
                            filterChain.doFilter(request, response);
                            return;
                        }
                    }
                } catch (IllegalArgumentException ignored) {
                    // Invalid base64
                }
            }

            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setHeader("WWW-Authenticate", "Basic realm=\"Co-pilot Control Plane\"");
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"error\":\"Unauthorized admin access\"}");
        } finally {
            TenantContext.clear();
        }
    }

    private boolean enforceRbac(HttpServletRequest request, HttpServletResponse response) throws IOException {
        TenantRole role = parseRoleHeader(request.getHeader("X-Admin-Role"));
        request.setAttribute(ATTR_ADMIN_ROLE, role);

        String method = request.getMethod();
        String path = request.getRequestURI();

        if (role == TenantRole.VIEWER && !SAFE_METHODS.contains(method)) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"error\":\"Forbidden: VIEWER role is read-only\"}");
            return false;
        }

        if (role == TenantRole.OPERATOR && !SAFE_METHODS.contains(method) && path != null) {
            boolean privileged = path.startsWith("/api/admin/policy/rollback/")
                    || path.contains("/approve-activate")
                    || path.endsWith("/approve")
                    || path.startsWith("/api/admin/ops/rotate-secret");
            if (privileged) {
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                response.getWriter().write("{\"error\":\"Forbidden: OPERATOR cannot approve/rollback policy or rotate secrets\"}");
                return false;
            }
        }
        return true;
    }

    private TenantRole parseRoleHeader(String raw) {
        if (raw == null || raw.isBlank()) {
            return TenantRole.OWNER;
        }
        try {
            return TenantRole.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            return TenantRole.VIEWER; // Fail-closed on unknown role
        }
    }

    private boolean verifyCsrfIfCookiePresent(HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (SAFE_METHODS.contains(request.getMethod())) {
            return true;
        }
        String cookieToken = findCookieValue(request, CSRF_COOKIE_NAME);
        if (cookieToken == null || cookieToken.isBlank()) {
            return true; // Stateless API call without browser CSRF cookie
        }
        String headerToken = request.getHeader(CSRF_HEADER_NAME);
        if (headerToken == null || headerToken.isBlank()) {
            headerToken = request.getParameter("_csrf");
        }
        if (headerToken == null || !constantTimeEquals(cookieToken, headerToken)) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"error\":\"Invalid or missing CSRF token\"}");
            return false;
        }
        return true;
    }

    private void ensureCsrfTokenForUi(HttpServletRequest request, HttpServletResponse response) {
        String path = request.getRequestURI();
        if (path == null || !path.startsWith("/ui")) {
            return;
        }
        String token = findCookieValue(request, CSRF_COOKIE_NAME);
        if (token == null || token.isBlank()) {
            byte[] bytes = new byte[16];
            SECURE_RANDOM.nextBytes(bytes);
            token = HexFormat.of().formatHex(bytes);
            response.addHeader("Set-Cookie", CSRF_COOKIE_NAME + "=" + token + "; Path=/; SameSite=Strict");
        }
        request.setAttribute(ATTR_CSRF_TOKEN, token);
    }

    private String findCookieValue(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie c : cookies) {
            if (name.equals(c.getName())) {
                return c.getValue();
            }
        }
        return null;
    }

    private Long parseTenantHeader(String header) {
        if (header == null || header.isBlank()) {
            return TenantContext.DEFAULT_TENANT_ID;
        }
        try {
            long parsed = Long.parseLong(header.trim());
            return parsed > 0 ? parsed : TenantContext.DEFAULT_TENANT_ID;
        } catch (NumberFormatException ex) {
            return TenantContext.DEFAULT_TENANT_ID;
        }
    }

    private boolean constantTimeEquals(String expected, String actual) {
        if (expected == null || actual == null) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8)
        );
    }
}

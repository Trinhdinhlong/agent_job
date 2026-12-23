package com.copilot.vlance.config;

/**
 * Thread-local tenant context for multi-tenant isolation.
 * Defaults to tenant 1L for backward-compatible single-tenant operations.
 */
public final class TenantContext {

    public static final long DEFAULT_TENANT_ID = 1L;

    private static final ThreadLocal<Long> CURRENT = new ThreadLocal<>();

    private TenantContext() {
    }

    public static void setTenantId(Long tenantId) {
        if (tenantId == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(tenantId);
        }
    }

    public static Long currentTenantId() {
        Long id = CURRENT.get();
        return id == null ? DEFAULT_TENANT_ID : id;
    }

    public static void clear() {
        CURRENT.remove();
    }
}

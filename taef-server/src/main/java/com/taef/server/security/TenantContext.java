package com.taef.server.security;

/**
 * Thread-local context managing the authenticated tenant (app_id) during the HTTP request lifecycle.
 *
 * <p>Always cleared in a {@code finally} block within the authentication filter.
 * Background workers explicitly do NOT use this context to prevent cross-thread pollution.
 */
public final class TenantContext {

    private static final ThreadLocal<String> CURRENT_TENANT = new ThreadLocal<>();

    private TenantContext() {
    }

    public static void setCurrentTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            CURRENT_TENANT.remove();
        } else {
            CURRENT_TENANT.set(tenantId.trim());
        }
    }

    public static String getCurrentTenant() {
        return CURRENT_TENANT.get();
    }

    public static boolean isPresent() {
        return CURRENT_TENANT.get() != null && !CURRENT_TENANT.get().isBlank();
    }

    public static void clear() {
        CURRENT_TENANT.remove();
    }
}

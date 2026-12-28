package com.abhijeet.ledger.common;

import java.util.regex.Pattern;

/**
 * Header names and validation. Tenant is passed explicitly through method parameters rather than a
 * ThreadLocal: every repository call visibly carries tenantId, which makes cross-tenant leaks easy to
 * spot in code review.
 */
public final class RequestHeaders {

    public static final String TENANT_ID = "X-Tenant-Id";
    public static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    public static final String IDEMPOTENT_REPLAYED = "Idempotent-Replayed";

    private static final Pattern TENANT_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]{1,64}$");
    private static final Pattern KEY_PATTERN = Pattern.compile("^[a-zA-Z0-9_:.-]{8,128}$");

    private RequestHeaders() {}

    public static String requireTenant(String tenantId) {
        if (tenantId == null || !TENANT_PATTERN.matcher(tenantId).matches()) {
            throw LedgerException.badRequest("INVALID_TENANT", TENANT_ID + " must match " + TENANT_PATTERN);
        }
        return tenantId;
    }

    public static String requireIdempotencyKey(String key) {
        if (key == null || !KEY_PATTERN.matcher(key).matches()) {
            throw LedgerException.badRequest(
                    "INVALID_IDEMPOTENCY_KEY", IDEMPOTENCY_KEY + " must be 8-128 chars of [a-zA-Z0-9_:.-]");
        }
        return key;
    }
}

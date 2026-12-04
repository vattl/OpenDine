package com.lanf.saas.tenant.service;

/**
 * 租户或门店隔离校验失败异常（防跨租户 IDOR 越权）。
 */
public class TenantAccessDeniedException extends RuntimeException {

    private final int code;

    public TenantAccessDeniedException(int code, String message) {
        super(message);
        this.code = code;
    }

    public int getCode() {
        return code;
    }
}

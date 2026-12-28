package com.abhijeet.ledger.common;

import org.springframework.http.HttpStatus;

/**
 * Business error with a stable machine-readable code. Rendered as RFC 9457 problem+json by
 * {@link GlobalExceptionHandler}.
 */
public class LedgerException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public LedgerException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    /** 404. Also used for another tenant's data, so we never reveal that a foreign ID exists. */
    public static LedgerException notFound(String what, Object id) {
        return new LedgerException(HttpStatus.NOT_FOUND, "NOT_FOUND", what + " " + id + " not found");
    }

    /** 422: the request is well-formed but breaks a business rule. */
    public static LedgerException unprocessable(String code, String message) {
        return new LedgerException(HttpStatus.UNPROCESSABLE_ENTITY, code, message);
    }

    public static LedgerException conflict(String code, String message) {
        return new LedgerException(HttpStatus.CONFLICT, code, message);
    }

    public static LedgerException badRequest(String code, String message) {
        return new LedgerException(HttpStatus.BAD_REQUEST, code, message);
    }
}

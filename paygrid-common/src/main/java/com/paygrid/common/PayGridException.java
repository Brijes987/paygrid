package com.paygrid.common;

import org.springframework.http.HttpStatus;

/** Base domain exception carrying an HTTP status and a stable machine-readable code. */
public class PayGridException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    public PayGridException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }

    public static PayGridException notFound(String what) {
        return new PayGridException(HttpStatus.NOT_FOUND, "NOT_FOUND", what + " not found");
    }
    public static PayGridException conflict(String code, String msg) {
        return new PayGridException(HttpStatus.CONFLICT, code, msg);
    }
    public static PayGridException badRequest(String code, String msg) {
        return new PayGridException(HttpStatus.BAD_REQUEST, code, msg);
    }
}

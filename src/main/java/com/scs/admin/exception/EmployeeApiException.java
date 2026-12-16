package com.scs.admin.exception;

import org.springframework.http.HttpStatus;

/** An error of the Employee Management APIs that carries its own HTTP status. */
public class EmployeeApiException extends RuntimeException {

    private final HttpStatus status;

    public EmployeeApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public static EmployeeApiException unauthorized(String message) {
        return new EmployeeApiException(HttpStatus.UNAUTHORIZED, message);
    }

    public static EmployeeApiException forbidden(String message) {
        return new EmployeeApiException(HttpStatus.FORBIDDEN, message);
    }

    public static EmployeeApiException notFound(String message) {
        return new EmployeeApiException(HttpStatus.NOT_FOUND, message);
    }

    public static EmployeeApiException badRequest(String message) {
        return new EmployeeApiException(HttpStatus.BAD_REQUEST, message);
    }

    public static EmployeeApiException conflict(String message) {
        return new EmployeeApiException(HttpStatus.CONFLICT, message);
    }
}

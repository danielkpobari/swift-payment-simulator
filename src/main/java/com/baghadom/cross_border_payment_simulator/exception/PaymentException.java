package com.baghadom.cross_border_payment_simulator.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/** Business error with a stable code the API returns to clients. */
@Getter
public class PaymentException extends RuntimeException {

    private final String code;
    private final HttpStatus status;

    public PaymentException(String code, HttpStatus status, String message) {
        super(message);
        this.code = code;
        this.status = status;
    }

    public static PaymentException badRequest(String code, String message) {
        return new PaymentException(code, HttpStatus.BAD_REQUEST, message);
    }

    public static PaymentException notFound(String code, String message) {
        return new PaymentException(code, HttpStatus.NOT_FOUND, message);
    }

    public static PaymentException conflict(String code, String message) {
        return new PaymentException(code, HttpStatus.CONFLICT, message);
    }

    public static PaymentException unprocessable(String code, String message) {
        return new PaymentException(code, HttpStatus.UNPROCESSABLE_ENTITY, message);
    }
}

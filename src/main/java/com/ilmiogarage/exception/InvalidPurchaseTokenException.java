package com.ilmiogarage.exception;

import org.springframework.http.HttpStatus;

public class InvalidPurchaseTokenException extends ApiException {
    public InvalidPurchaseTokenException(String message) {
        super(HttpStatus.BAD_REQUEST, ErrorCode.INVALID_PURCHASE_TOKEN, message);
    }
}

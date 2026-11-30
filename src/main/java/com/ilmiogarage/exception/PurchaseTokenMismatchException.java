package com.ilmiogarage.exception;

import org.springframework.http.HttpStatus;

public class PurchaseTokenMismatchException extends ApiException {
    public PurchaseTokenMismatchException(String message) {
        super(HttpStatus.BAD_REQUEST, ErrorCode.PURCHASE_TOKEN_MISMATCH, message);
    }
}

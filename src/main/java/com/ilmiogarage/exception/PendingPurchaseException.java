package com.ilmiogarage.exception;

import org.springframework.http.HttpStatus;

public class PendingPurchaseException extends ApiException {
    public PendingPurchaseException(String message) {
        super(HttpStatus.BAD_REQUEST, ErrorCode.PENDING_PURCHASE, message);
    }
}

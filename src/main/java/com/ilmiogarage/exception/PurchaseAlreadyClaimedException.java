package com.ilmiogarage.exception;

import org.springframework.http.HttpStatus;

public class PurchaseAlreadyClaimedException extends ApiException {
    public PurchaseAlreadyClaimedException(String message) {
        super(HttpStatus.CONFLICT, ErrorCode.PURCHASE_ALREADY_CLAIMED, message);
    }
}

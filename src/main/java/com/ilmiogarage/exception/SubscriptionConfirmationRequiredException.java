package com.ilmiogarage.exception;

import org.springframework.http.HttpStatus;

public class SubscriptionConfirmationRequiredException extends ApiException {

    public SubscriptionConfirmationRequiredException(String message) {
        super(HttpStatus.CONFLICT, ErrorCode.SUBSCRIPTION_CONFIRMATION_REQUIRED, message);
    }
}

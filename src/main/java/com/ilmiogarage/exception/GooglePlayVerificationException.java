package com.ilmiogarage.exception;

import org.springframework.http.HttpStatus;

public class GooglePlayVerificationException extends ApiException {
    public GooglePlayVerificationException(String message) {
        super(HttpStatus.BAD_GATEWAY, ErrorCode.GOOGLE_PLAY_VERIFICATION_FAILED, message);
    }

    public GooglePlayVerificationException(String message, HttpStatus status) {
        super(status, ErrorCode.GOOGLE_PLAY_VERIFICATION_FAILED, message);
    }
}

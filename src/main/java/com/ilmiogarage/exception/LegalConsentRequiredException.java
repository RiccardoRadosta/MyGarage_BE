package com.ilmiogarage.exception;

import org.springframework.http.HttpStatus;

public class LegalConsentRequiredException extends ApiException {

    public LegalConsentRequiredException(String message) {
        super(HttpStatus.BAD_REQUEST, ErrorCode.LEGAL_CONSENT_REQUIRED, message);
    }
}

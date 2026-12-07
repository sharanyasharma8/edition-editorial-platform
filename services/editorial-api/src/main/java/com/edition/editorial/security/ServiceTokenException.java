package com.edition.editorial.security;

public final class ServiceTokenException extends RuntimeException {

    private final ServiceTokenErrorCode code;

    public ServiceTokenException(ServiceTokenErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    public ServiceTokenErrorCode getCode() {
        return code;
    }
}

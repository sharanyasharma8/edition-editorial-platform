package com.edition.editorial.security;

public enum ServiceTokenErrorCode {
    AUTHENTICATION_REQUIRED,
    INVALID_SERVICE_TOKEN,
    EXPIRED_SERVICE_TOKEN,
    REPLAYED_SERVICE_TOKEN,
    SERVICE_AUTH_NOT_CONFIGURED
}

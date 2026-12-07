package com.edition.editorial.api;

public record ApiErrorResponse(
        String code,
        String message,
        String requestId) {
}

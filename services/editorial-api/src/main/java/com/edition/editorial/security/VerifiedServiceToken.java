package com.edition.editorial.security;

import java.time.Instant;

public record VerifiedServiceToken(
        String userId,
        String tokenId,
        Instant expiresAt) {
}

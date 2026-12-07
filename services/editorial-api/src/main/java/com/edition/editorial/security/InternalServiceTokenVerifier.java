package com.edition.editorial.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.math.BigDecimal;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Verifies HS256 tokens issued only by the trusted Next.js server-side BFF.
 * The browser must never receive the shared HMAC secret or mint these tokens.
 */
@Component
public class InternalServiceTokenVerifier {

    private static final String ISSUER = "edition-next-bff";
    private static final String AUDIENCE = "edition-editorial-api";
    private static final String REQUIRED_SCOPE = "editorial:write";
    private static final Duration MAX_TOKEN_LIFETIME = Duration.ofSeconds(60);
    private static final Duration CLOCK_SKEW = Duration.ofSeconds(15);

    private final ObjectMapper objectMapper;
    private final byte[] secret;

    public InternalServiceTokenVerifier(
            ObjectMapper objectMapper,
            @Value("${edition.service-auth.secret-base64:}") String secretBase64) {
        this.objectMapper = objectMapper;
        if (secretBase64 == null || secretBase64.isBlank()) {
            this.secret = new byte[0];
            return;
        }
        try {
            this.secret = Base64.getDecoder().decode(secretBase64);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("EDITION_SERVICE_AUTH_SECRET_BASE64 must be valid Base64.", exception);
        }
        if (this.secret.length < 32) {
            throw new IllegalStateException("EDITION_SERVICE_AUTH_SECRET_BASE64 must decode to at least 32 bytes.");
        }
    }

    public VerifiedServiceToken verify(String compactToken) {
        if (secret.length == 0) {
            throw new ServiceTokenException(
                    ServiceTokenErrorCode.SERVICE_AUTH_NOT_CONFIGURED,
                    "The internal editorial API is not configured for service authentication.");
        }
        if (compactToken == null || compactToken.length() > 8192) {
            throw invalid();
        }

        String[] parts = compactToken.split("\\.", -1);
        if (parts.length != 3 || parts[0].isBlank() || parts[1].isBlank() || parts[2].isBlank()) {
            throw invalid();
        }

        try {
            byte[] headerBytes = Base64.getUrlDecoder().decode(parts[0]);
            byte[] payloadBytes = Base64.getUrlDecoder().decode(parts[1]);
            byte[] providedSignature = Base64.getUrlDecoder().decode(parts[2]);
            Map<?, ?> header = objectMapper.readValue(headerBytes, Map.class);
            Map<?, ?> claims = objectMapper.readValue(payloadBytes, Map.class);

            if (!"HS256".equals(header.get("alg")) || !"JWT".equals(header.get("typ"))) {
                throw invalid();
            }

            byte[] expectedSignature = sign(parts[0] + "." + parts[1]);
            if (!MessageDigest.isEqual(expectedSignature, providedSignature)) {
                throw invalid();
            }

            String issuer = stringClaim(claims, "iss");
            String audience = stringClaim(claims, "aud");
            String subject = stringClaim(claims, "sub");
            String scope = stringClaim(claims, "scope");
            String tokenId = stringClaim(claims, "jti");
            long issuedAt = numericClaim(claims, "iat");
            long expiresAt = numericClaim(claims, "exp");

            if (!ISSUER.equals(issuer)
                    || !AUDIENCE.equals(audience)
                    || !REQUIRED_SCOPE.equals(scope)
                    || subject.isBlank()
                    || subject.length() > 200
                    || tokenId.isBlank()
                    || tokenId.length() > 128) {
                throw invalid();
            }

            Instant now = Instant.now();
            Instant issued = Instant.ofEpochSecond(issuedAt);
            Instant expiry = Instant.ofEpochSecond(expiresAt);
            if (!expiry.isAfter(now)) {
                throw new ServiceTokenException(
                        ServiceTokenErrorCode.EXPIRED_SERVICE_TOKEN,
                        "The internal service token has expired.");
            }
            if (issued.isAfter(now.plus(CLOCK_SKEW))
                    || !expiry.isAfter(issued)
                    || Duration.between(issued, expiry).compareTo(MAX_TOKEN_LIFETIME) > 0
                    || issued.isBefore(now.minus(MAX_TOKEN_LIFETIME).minus(CLOCK_SKEW))) {
                throw invalid();
            }

            return new VerifiedServiceToken(subject, tokenId, expiry);
        } catch (JacksonException | IllegalArgumentException | DateTimeException exception) {
            throw invalid();
        }
    }

    private byte[] sign(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.US_ASCII));
        } catch (Exception exception) {
            throw new IllegalStateException("HMAC verification is unavailable.", exception);
        }
    }

    private String stringClaim(Map<?, ?> claims, String name) {
        Object value = claims.get(name);
        if (!(value instanceof String text)) throw invalid();
        return text;
    }

    private long numericClaim(Map<?, ?> claims, String name) {
        Object value = claims.get(name);
        if (!(value instanceof Number number)) throw invalid();
        try {
            return new BigDecimal(number.toString()).longValueExact();
        } catch (ArithmeticException | NumberFormatException exception) {
            throw invalid();
        }
    }

    private ServiceTokenException invalid() {
        return new ServiceTokenException(
                ServiceTokenErrorCode.INVALID_SERVICE_TOKEN,
                "The internal service token is invalid.");
    }
}

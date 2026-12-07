package com.edition.editorial.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;

class InternalServiceTokenVerifierTest {

    private static final byte[] SECRET =
            "a-local-test-key-with-at-least-thirty-two-bytes".getBytes(StandardCharsets.UTF_8);
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void acceptsAValidShortLivedBffToken() throws Exception {
        InternalServiceTokenVerifier verifier = verifier();
        Instant now = Instant.ofEpochSecond(Instant.now().getEpochSecond());
        String token = token(claims(now, now.plusSeconds(45)), SECRET);

        VerifiedServiceToken verified = verifier.verify(token);

        assertThat(verified.userId()).isEqualTo("user-123");
        assertThat(verified.tokenId()).isEqualTo("request-unique-123");
        assertThat(verified.expiresAt()).isEqualTo(now.plusSeconds(45));
    }

    @Test
    void rejectsTamperedPayloadOrSignature() throws Exception {
        InternalServiceTokenVerifier verifier = verifier();
        Instant now = Instant.now();
        String token = token(claims(now, now.plusSeconds(45)), SECRET);
        String[] parts = token.split("\\.");
        String altered = parts[0] + "." + parts[1] + "." + encode("tampered".getBytes(StandardCharsets.UTF_8));

        assertInvalid(verifier, altered);
    }

    @Test
    void rejectsExpiredTokens() throws Exception {
        Instant now = Instant.now();
        assertThatThrownBy(() -> verifier().verify(token(
                claims(now.minusSeconds(120), now.minusSeconds(60)), SECRET)))
                .isInstanceOf(ServiceTokenException.class)
                .satisfies(error -> assertThat(((ServiceTokenException) error).getCode())
                        .isEqualTo(ServiceTokenErrorCode.EXPIRED_SERVICE_TOKEN));
    }

    @Test
    void rejectsTokensWithWrongIssuerAudienceOrScope() throws Exception {
        Instant now = Instant.now();
        for (String claim : new String[] {"iss", "aud", "scope"}) {
            Map<String, Object> claims = claims(now, now.plusSeconds(45));
            claims.put(claim, switch (claim) {
                case "iss" -> "untrusted-issuer";
                case "aud" -> "different-api";
                default -> "editorial:admin";
            });
            assertInvalid(verifier(), token(claims, SECRET));
        }
    }

    @Test
    void rejectsLongLivedTokens() throws Exception {
        Instant now = Instant.now();
        assertInvalid(verifier(), token(claims(now, now.plusSeconds(300)), SECRET));
    }

    @Test
    void rejectsMissingServiceSecretWithoutFallingBackToAnOpenEndpoint() {
        InternalServiceTokenVerifier verifier =
                new InternalServiceTokenVerifier(mapper, "");

        assertThatThrownBy(() -> verifier.verify("anything"))
                .isInstanceOf(ServiceTokenException.class)
                .satisfies(error -> assertThat(((ServiceTokenException) error).getCode())
                        .isEqualTo(ServiceTokenErrorCode.SERVICE_AUTH_NOT_CONFIGURED));
    }

    @Test
    void rejectsOutOfRangeAndNonIntegralNumericTimeClaims() throws Exception {
        Instant now = Instant.now();

        Map<String, Object> outOfRange = claims(now, now.plusSeconds(45));
        outOfRange.put("iat", Long.MAX_VALUE);
        assertInvalid(verifier(), token(outOfRange, SECRET));

        Map<String, Object> fractional = claims(now, now.plusSeconds(45));
        fractional.put("exp", now.plusSeconds(45).getEpochSecond() + 0.5d);
        assertInvalid(verifier(), token(fractional, SECRET));
    }

    private InternalServiceTokenVerifier verifier() {
        return new InternalServiceTokenVerifier(mapper, Base64.getEncoder().encodeToString(SECRET));
    }

    private Map<String, Object> claims(Instant issued, Instant expires) {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", "edition-next-bff");
        claims.put("aud", "edition-editorial-api");
        claims.put("sub", "user-123");
        claims.put("scope", "editorial:write");
        claims.put("jti", "request-unique-123");
        claims.put("iat", issued.getEpochSecond());
        claims.put("exp", expires.getEpochSecond());
        return claims;
    }

    private String token(Map<String, Object> claims, byte[] secret) throws Exception {
        String header = encode(mapper.writeValueAsBytes(Map.of("alg", "HS256", "typ", "JWT")));
        String payload = encode(mapper.writeValueAsBytes(claims));
        String signingInput = header + "." + payload;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret, "HmacSHA256"));
        return signingInput + "." + encode(mac.doFinal(signingInput.getBytes(StandardCharsets.US_ASCII)));
    }

    private String encode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private void assertInvalid(InternalServiceTokenVerifier verifier, String token) {
        assertThatThrownBy(() -> verifier.verify(token))
                .isInstanceOf(ServiceTokenException.class)
                .satisfies(error -> assertThat(((ServiceTokenException) error).getCode())
                        .isEqualTo(ServiceTokenErrorCode.INVALID_SERVICE_TOKEN));
    }
}

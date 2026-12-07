package com.edition.editorial.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("postgres-test")
@TestPropertySource(properties = {
        "edition.service-auth.secret-base64=ZWRpdGlvbi1jaS1zZXJ2aWNlLXNlY3JldC1rZXktMzItYnl0ZXM="
})
@EnabledIfSystemProperty(named = "edition.postgres.integration", matches = "true")
class InternalServiceAuthenticationFilterIntegrationTest {

    private static final byte[] SECRET = Base64.getDecoder().decode(
            "ZWRpdGlvbi1jaS1zZXJ2aWNlLXNlY3JldC1rZXktMzItYnl0ZXM=");

private static final String VALID_REVISION_REQUEST = """
            {
              "expectedAggregateVersion": 1,
              "idempotencyKey": "filter-test-idempotency",
              "content": {
                "slug": "filter-test-story",
                "title": "A valid integration test headline",
                "dek": "A sufficiently long deck for this article test.",
                "category": "Culture",
                "tags": [],
                "body": "A valid editorial body for the request binding test.",
                "heroImage": "https://images.example.test/hero.jpg",
                "heroAlt": "A descriptive editorial photograph",
                "imageCredit": "Photographer / agency",
                "galleryImages": [],
                "seoMetadata": {},
                "readMinutes": 4,
                "featured": false
              }
            }
            """;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void rejectsInternalRequestsWithoutABearerToken() throws Exception {
        mockMvc.perform(post("/internal/v1/publications/missing/articles/missing/revisions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_REVISION_REQUEST))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    @Test
    void rejectsReplayOfTheSameOneTimeServiceToken() throws Exception {
        String token = token("user-from-verified-bff", "one-time-request-123");

        mockMvc.perform(post("/internal/v1/publications/missing/articles/missing/revisions")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_REVISION_REQUEST))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ARTICLE_NOT_FOUND"));

        mockMvc.perform(post("/internal/v1/publications/missing/articles/missing/revisions")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_REVISION_REQUEST))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("REPLAYED_SERVICE_TOKEN"));
    }

    private String token(String userId, String tokenId) throws Exception {
        long now = Instant.now().getEpochSecond();
        String header = encode(objectMapper.writeValueAsBytes(Map.of(
                "alg", "HS256",
                "typ", "JWT")));
        String payload = encode(objectMapper.writeValueAsBytes(Map.of(
                "iss", "edition-next-bff",
                "aud", "edition-editorial-api",
                "sub", userId,
                "scope", "editorial:write",
                "jti", tokenId,
                "iat", now,
                "exp", now + 45)));
        String signingInput = header + "." + payload;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET, "HmacSHA256"));
        return signingInput + "." + encode(mac.doFinal(signingInput.getBytes(StandardCharsets.US_ASCII)));
    }

    private String encode(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }
}

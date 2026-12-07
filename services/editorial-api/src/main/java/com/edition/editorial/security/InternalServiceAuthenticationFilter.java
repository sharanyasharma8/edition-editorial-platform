package com.edition.editorial.security;

import java.io.IOException;
import java.sql.Timestamp;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import tools.jackson.databind.ObjectMapper;

import com.edition.editorial.commands.VerifiedEditorialActor;
import com.edition.editorial.api.ApiErrorResponse;

/**
 * Protects only /internal/v1/** endpoints. Health and actuator probes remain
 * separately exposed. A valid token is single-use and carries no client role.
 */
@Component
public class InternalServiceAuthenticationFilter extends OncePerRequestFilter {

    public static final String ACTOR_ATTRIBUTE = "com.edition.editorial.commands.VerifiedEditorialActor";

    private final InternalServiceTokenVerifier verifier;
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public InternalServiceAuthenticationFilter(
            InternalServiceTokenVerifier verifier,
            JdbcTemplate jdbc,
            ObjectMapper objectMapper) {
        this.verifier = verifier;
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/internal/v1/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String authorization = request.getHeader("Authorization");
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            writeError(response, 401, ServiceTokenErrorCode.AUTHENTICATION_REQUIRED);
            return;
        }

        try {
            VerifiedServiceToken token = verifier.verify(authorization.substring(7));
            jdbc.update("""
                    DELETE FROM "ServiceRequestNonce"
                    WHERE "expiresAt" <= CURRENT_TIMESTAMP
                    """);
            int accepted = jdbc.update("""
                    INSERT INTO "ServiceRequestNonce" ("jti", "expiresAt")
                    VALUES (?, ?)
                    ON CONFLICT ("jti") DO NOTHING
                    """, token.tokenId(), Timestamp.from(token.expiresAt()));

            if (accepted != 1) {
                writeError(response, 401, ServiceTokenErrorCode.REPLAYED_SERVICE_TOKEN);
                return;
            }

            request.setAttribute(ACTOR_ATTRIBUTE, new VerifiedEditorialActor(token.userId()));
            filterChain.doFilter(request, response);
        } catch (ServiceTokenException exception) {
            int status = exception.getCode() == ServiceTokenErrorCode.SERVICE_AUTH_NOT_CONFIGURED
                    ? 503 : 401;
            writeError(response, status, exception.getCode());
        }
    }

    private void writeError(
            HttpServletResponse response,
            int status,
            ServiceTokenErrorCode code) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding("UTF-8");
        response.setContentType("application/problem+json");
        objectMapper.writeValue(response.getOutputStream(),
                new ApiErrorResponse(code.name(), "Internal service authentication failed.",
                        null));
    }
}

-- Service tokens are short-lived and single-use. This table stores only their jti
-- and expiry, never the bearer token or its signature.
CREATE TABLE "ServiceRequestNonce" (
    "jti" VARCHAR(128) NOT NULL,
    "expiresAt" TIMESTAMPTZ NOT NULL,
    "createdAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT "ServiceRequestNonce_pkey" PRIMARY KEY ("jti"),
    CONSTRAINT "ServiceRequestNonce_expiry_check" CHECK ("expiresAt" > "createdAt")
);
CREATE INDEX "ServiceRequestNonce_expiry_idx" ON "ServiceRequestNonce"("expiresAt");

/**
 * Demo credentials are permitted in development/test and in the explicitly
 * isolated Render Free portfolio profile only. A generic production deployment
 * must use database-backed users.
 */
export function isDemoAuthenticationAllowed(
  nodeEnv = process.env.NODE_ENV,
  renderFreeDemo = process.env.RENDER_FREE_DEMO,
  enableDemoAuth = process.env.ENABLE_DEMO_AUTH,
): boolean {
  if (nodeEnv !== "production") return true;
  return renderFreeDemo === "true" && enableDemoAuth === "true";
}

/**
 * Server-side session revocation is intentionally opt-in during the writer
 * migration. It is safe to enable only when PostgreSQL is the active session
 * store; the Render Free JSON demo must keep using its stateless demo session.
 */
export function shouldEnableDatabaseSessionRevocation(
  enabled = process.env.EDITION_SESSION_REVOCATION_ENABLED,
  databaseEnabled = process.env.EDITION_USE_DB,
): boolean {
  if (enabled !== "true") return false;
  if (databaseEnabled !== "true") {
    throw new Error("Database session revocation requires EDITION_USE_DB=true.");
  }
  return true;
}

export function isSessionRevocationEnabled(
  enabled = process.env.EDITION_SESSION_REVOCATION_ENABLED,
  databaseEnabled = process.env.EDITION_USE_DB,
): boolean {
  if (enabled !== "true") return false;
  if (databaseEnabled !== "true") {
    throw new Error("Database session revocation requires EDITION_USE_DB=true.");
  }
  return true;
}

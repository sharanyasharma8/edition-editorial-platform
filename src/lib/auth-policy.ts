/**
 * Demo identities are a local-development convenience only.
 * Production authentication must use a database-backed account.
 */
export function isDemoAuthenticationAllowed(nodeEnv = process.env.NODE_ENV): boolean {
  return nodeEnv !== "production";
}

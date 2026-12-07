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

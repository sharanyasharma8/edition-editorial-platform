import { describe, expect, it } from "vitest";
import { isDemoAuthenticationAllowed, isSessionRevocationEnabled } from "@/lib/auth-policy";

describe("demo authentication policy", () => {
  it("allows local demo identities during development and tests", () => {
    expect(isDemoAuthenticationAllowed("development", "false", "false")).toBe(true);
    expect(isDemoAuthenticationAllowed("test", "false", "false")).toBe(true);
  });

  it("rejects demo identities in a normal production deployment", () => {
    expect(isDemoAuthenticationAllowed("production", "false", "false")).toBe(false);
    expect(isDemoAuthenticationAllowed("production", "false", "true")).toBe(false);
    expect(isDemoAuthenticationAllowed("production", "true", "false")).toBe(false);
  });

  it("allows demo identities only when both Render Free demo gates are explicit", () => {
    expect(isDemoAuthenticationAllowed("production", "true", "true")).toBe(true);
  });
});

describe("database session revocation policy", () => {
  it("remains disabled unless explicitly enabled", () => {
    expect(isSessionRevocationEnabled("false", "true")).toBe(false);
    expect(isSessionRevocationEnabled(undefined, "true")).toBe(false);
  });

  it("requires the PostgreSQL repository before enabling revocation", () => {
    expect(() => isSessionRevocationEnabled("true", "false")).toThrow(
      "Database session revocation requires EDITION_USE_DB=true.",
    );
    expect(isSessionRevocationEnabled("true", "true")).toBe(true);
  });
});

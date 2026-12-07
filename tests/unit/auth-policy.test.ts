import { describe, expect, it } from "vitest";
import { isDemoAuthenticationAllowed } from "@/lib/auth-policy";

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

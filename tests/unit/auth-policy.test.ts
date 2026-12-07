import { describe, expect, it } from "vitest";
import { isDemoAuthenticationAllowed } from "@/lib/auth-policy";

describe("demo authentication policy", () => {
  it("allows local demo identities during development and tests", () => {
    expect(isDemoAuthenticationAllowed("development")).toBe(true);
    expect(isDemoAuthenticationAllowed("test")).toBe(true);
  });

  it("never allows demo identities in a production process", () => {
    expect(isDemoAuthenticationAllowed("production")).toBe(false);
  });
});

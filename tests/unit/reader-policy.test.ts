import { describe, expect, it } from "vitest";
import { isJavaReaderEnabled } from "@/lib/reader-policy";

describe("Java reader rollout policy", () => {
  it("keeps the existing Prisma reader when the feature flag is absent or false", () => {
    expect(isJavaReaderEnabled(undefined, "true", "https://editorial.example")).toBe(false);
    expect(isJavaReaderEnabled("false", "true", "https://editorial.example")).toBe(false);
  });

  it("requires the durable database profile before enabling Java reads", () => {
    expect(() => isJavaReaderEnabled("true", "false", "https://editorial.example"))
      .toThrow("The Java reader requires EDITION_USE_DB=true.");
  });

  it("requires a Java service URL before enabling the reader", () => {
    expect(() => isJavaReaderEnabled("true", "true", undefined))
      .toThrow("EDITION_EDITORIAL_API_URL is required when the Java reader is enabled.");
  });

  it("enables Java reads only when the explicit flag, database and URL are present", () => {
    expect(isJavaReaderEnabled("true", "true", "https://editorial.example")).toBe(true);
  });
});

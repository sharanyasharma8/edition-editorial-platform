import { describe, expect, it } from "vitest";
import { getExternalProcessingDenial } from "@/lib/ai-processing-policy";

describe("external AI processing policy", () => {
  it.each(["EDITOR", "ADMIN"] as const)(
    "%s can authorize a request when the operator and request gates are enabled",
    (role) => {
      expect(getExternalProcessingDenial(role, true, true)).toBeNull();
    },
  );

  it("does not allow an author to send unpublished drafts to an external provider", () => {
    expect(getExternalProcessingDenial("AUTHOR", true, true)).toMatchObject({
      status: 403,
    });
  });

  it("fails closed when the operator has disabled external processing", () => {
    expect(getExternalProcessingDenial("EDITOR", false, true)).toMatchObject({
      status: 503,
    });
  });

  it("requires explicit per-request consent from an authorized editor", () => {
    expect(getExternalProcessingDenial("EDITOR", true, false)).toMatchObject({
      status: 400,
    });
  });
});

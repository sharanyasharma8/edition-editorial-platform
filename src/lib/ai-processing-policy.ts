import type { UserRole } from "@/lib/types";

export type ExternalProcessingDenial = {
  status: 400 | 403 | 503;
  message: string;
};

/**
 * External processing is a separate decision from access to deterministic demo
 * suggestions. It requires operator enablement, an editor/admin role, and
 * explicit consent for this request.
 */
export function getExternalProcessingDenial(
  role: UserRole,
  serverEnabled: boolean,
  consentGiven: boolean,
): ExternalProcessingDenial | null {
  if (!serverEnabled) {
    return {
      status: 503,
      message: "External AI processing is disabled by server policy. No draft text was sent to a provider.",
    };
  }

  if (role !== "EDITOR" && role !== "ADMIN") {
    return {
      status: 403,
      message: "External AI processing requires editor or administrator authorization. No draft text was sent to a provider.",
    };
  }

  if (!consentGiven) {
    return {
      status: 400,
      message: "Confirm that this draft is approved for external AI processing before continuing.",
    };
  }

  return null;
}

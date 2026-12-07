import "server-only";

import { randomUUID } from "node:crypto";
import { SignJWT } from "jose";
import type { components } from "@/lib/generated/editorial-api";
import { getSession } from "@/lib/auth";

export type JavaSaveRevisionRequest = components["schemas"]["SaveRevisionRequest"];
export type JavaRevisionSaveResult = components["schemas"]["RevisionSaveResult"];
export type JavaCreateArticleCommand = components["schemas"]["CreateArticleCommand"];
export type JavaCreateArticleResult = components["schemas"]["CreateArticleResult"];
export type JavaEditorialWorkflowCommand = components["schemas"]["EditorialWorkflowCommand"];
export type JavaWorkflowCommandResult = components["schemas"]["WorkflowCommandResult"];
export type JavaEditorialApiErrorBody = components["schemas"]["ApiError"];

export class JavaEditorialApiError extends Error {
  constructor(
    readonly code: string,
    readonly status: number,
    message: string,
  ) {
    super(message);
    this.name = "JavaEditorialApiError";
  }
}

/**
 * Creates a one-request service token from the existing verified HTTP-only
 * session. The browser cannot choose the subject, role, organization or scope.
 * Java rechecks the active organization/publication membership and article
 * assignment from PostgreSQL before executing the command.
 */
async function createBffServiceToken(): Promise<string> {
  const session = await getSession();
  if (!session) {
    throw new JavaEditorialApiError(
      "AUTHENTICATION_REQUIRED",
      401,
      "An authenticated editorial session is required.",
    );
  }

  const secretBase64 = process.env.EDITION_BFF_HMAC_SECRET_BASE64;
  if (!secretBase64) {
    throw new JavaEditorialApiError(
      "SERVICE_AUTH_NOT_CONFIGURED",
      503,
      "The Java editorial service is not configured for BFF authentication.",
    );
  }

  const secret = Buffer.from(secretBase64, "base64");
  if (secret.length < 32) {
    throw new JavaEditorialApiError(
      "SERVICE_AUTH_NOT_CONFIGURED",
      503,
      "The internal service key must decode to at least 32 bytes.",
    );
  }

  return new SignJWT({ scope: "editorial:write" })
    .setProtectedHeader({ alg: "HS256", typ: "JWT" })
    .setIssuer("edition-next-bff")
    .setAudience("edition-editorial-api")
    .setSubject(session.id)
    .setJti(randomUUID())
    .setIssuedAt()
    .setExpirationTime("45s")
    .sign(secret);
}

/**
 * Calls the internal Java draft-revision command. The caller is responsible for
 * the browser-facing Origin/CSRF check before invoking this BFF helper. This
 * function is server-only and always derives the actor from getSession().
 *
 * This client is available for the controlled cutover, but existing CMS routes
 * are deliberately not switched until the Java command/query parity gates pass.
 */
export async function saveDraftRevisionInJava(
  publicationId: string,
  articleId: string,
  request: JavaSaveRevisionRequest,
): Promise<JavaRevisionSaveResult> {
  if (!publicationId.trim() || !articleId.trim()) {
    throw new JavaEditorialApiError("INVALID_REQUEST", 400, "Publication and article IDs are required.");
  }

  const configuredBaseUrl = process.env.EDITION_EDITORIAL_API_URL;
  if (!configuredBaseUrl) {
    throw new JavaEditorialApiError(
      "EDITORIAL_API_UNAVAILABLE",
      503,
      "The Java editorial API URL is not configured.",
    );
  }

  let baseUrl: URL;
  try {
    baseUrl = new URL(configuredBaseUrl);
  } catch {
    throw new JavaEditorialApiError(
      "EDITORIAL_API_CONFIGURATION_INVALID",
      503,
      "The Java editorial API URL is invalid.",
    );
  }

  if (baseUrl.username || baseUrl.password || baseUrl.search || baseUrl.hash) {
    throw new JavaEditorialApiError(
      "EDITORIAL_API_CONFIGURATION_INVALID",
      503,
      "The Java editorial API URL must not contain credentials, query parameters or fragments.",
    );
  }
  if (process.env.NODE_ENV === "production" && baseUrl.protocol !== "https:") {
    throw new JavaEditorialApiError(
      "EDITORIAL_API_CONFIGURATION_INVALID",
      503,
      "The Java editorial API must use HTTPS in production.",
    );
  }
  if (baseUrl.protocol !== "https:" && baseUrl.hostname !== "localhost" && baseUrl.hostname !== "127.0.0.1") {
    throw new JavaEditorialApiError(
      "EDITORIAL_API_CONFIGURATION_INVALID",
      503,
      "HTTP is permitted only for local Java development.",
    );
  }

  const token = await createBffServiceToken();
  const endpoint = new URL(
    `/internal/v1/publications/${encodeURIComponent(publicationId)}/articles/${encodeURIComponent(articleId)}/revisions`,
    baseUrl,
  );

  let response: Response;
  try {
    response = await fetch(endpoint, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${token}`,
        "Content-Type": "application/json",
        Accept: "application/json, application/problem+json",
      },
      body: JSON.stringify(request),
      cache: "no-store",
      redirect: "error",
      signal: AbortSignal.timeout(5_000),
    });
  } catch {
    throw new JavaEditorialApiError(
      "EDITORIAL_API_UNAVAILABLE",
      503,
      "The Java editorial service could not be reached.",
    );
  }

  let payload: unknown;
  try {
    payload = await response.json();
  } catch {
    throw new JavaEditorialApiError(
      "EDITORIAL_API_INVALID_RESPONSE",
      502,
      "The Java editorial service returned an invalid response.",
    );
  }

  if (!response.ok) {
    const error = payload as Partial<JavaEditorialApiErrorBody>;
    throw new JavaEditorialApiError(
      typeof error.code === "string" ? error.code : "EDITORIAL_API_ERROR",
      response.status,
      typeof error.message === "string" ? error.message : "The Java editorial command failed.",
    );
  }

  return payload as JavaRevisionSaveResult;
}

/**
 * Calls a private Java editorial workflow transition. Browser-facing routes
 * must enforce same-origin checks and rate limits before invoking this helper.
 * The actor is always derived from the verified session, never from request
 * fields. The helper is intentionally not wired into active CMS routes yet.
 */
export async function executeEditorialWorkflowInJava(
  publicationId: string,
  articleId: string,
  request: JavaEditorialWorkflowCommand,
): Promise<JavaWorkflowCommandResult> {
  if (!publicationId.trim() || !articleId.trim()) {
    throw new JavaEditorialApiError("INVALID_REQUEST", 400, "Publication and article IDs are required.");
  }

  const configuredBaseUrl = process.env.EDITION_EDITORIAL_API_URL;
  if (!configuredBaseUrl) {
    throw new JavaEditorialApiError(
      "EDITORIAL_API_UNAVAILABLE",
      503,
      "The Java editorial API URL is not configured.",
    );
  }

  let baseUrl: URL;
  try {
    baseUrl = new URL(configuredBaseUrl);
  } catch {
    throw new JavaEditorialApiError(
      "EDITORIAL_API_CONFIGURATION_INVALID",
      503,
      "The Java editorial API URL is invalid.",
    );
  }

  if (baseUrl.username || baseUrl.password || baseUrl.search || baseUrl.hash) {
    throw new JavaEditorialApiError(
      "EDITORIAL_API_CONFIGURATION_INVALID",
      503,
      "The Java editorial API URL must not contain credentials, query parameters or fragments.",
    );
  }
  if (process.env.NODE_ENV === "production" && baseUrl.protocol !== "https:") {
    throw new JavaEditorialApiError(
      "EDITORIAL_API_CONFIGURATION_INVALID",
      503,
      "The Java editorial API must use HTTPS in production.",
    );
  }
  if (baseUrl.protocol !== "https:" && baseUrl.hostname !== "localhost" && baseUrl.hostname !== "127.0.0.1") {
    throw new JavaEditorialApiError(
      "EDITORIAL_API_CONFIGURATION_INVALID",
      503,
      "HTTP is permitted only for local Java development.",
    );
  }

  const token = await createBffServiceToken();
  const endpoint = new URL(
    "/internal/v1/publications/" + encodeURIComponent(publicationId)
      + "/articles/" + encodeURIComponent(articleId) + "/workflow",
    baseUrl,
  );

  let response: Response;
  try {
    response = await fetch(endpoint, {
      method: "POST",
      headers: {
        Authorization: "Bearer " + token,
        "Content-Type": "application/json",
        Accept: "application/json, application/problem+json",
      },
      body: JSON.stringify(request),
      cache: "no-store",
      redirect: "error",
      signal: AbortSignal.timeout(5_000),
    });
  } catch {
    throw new JavaEditorialApiError(
      "EDITORIAL_API_UNAVAILABLE",
      503,
      "The Java editorial service could not be reached.",
    );
  }

  let payload: unknown;
  try {
    payload = await response.json();
  } catch {
    throw new JavaEditorialApiError(
      "EDITORIAL_API_INVALID_RESPONSE",
      502,
      "The Java editorial service returned an invalid response.",
    );
  }

  if (!response.ok) {
    const error = payload as Partial<JavaEditorialApiErrorBody>;
    throw new JavaEditorialApiError(
      typeof error.code === "string" ? error.code : "EDITORIAL_API_ERROR",
      response.status,
      typeof error.message === "string" ? error.message : "The Java editorial workflow command failed.",
    );
  }

  return payload as JavaWorkflowCommandResult;
}

/**
 * Calls the private Java create-draft command. Any browser-facing route must
 * perform its same-origin and rate-limit checks before calling this helper.
 * The user identity is derived from getSession(), never from request fields.
 */
export async function createDraftArticleInJava(
  publicationId: string,
  request: JavaCreateArticleCommand,
): Promise<JavaCreateArticleResult> {
  if (!publicationId.trim()) {
    throw new JavaEditorialApiError("INVALID_REQUEST", 400, "Publication ID is required.");
  }
  const configuredBaseUrl = process.env.EDITION_EDITORIAL_API_URL;
  if (!configuredBaseUrl) {
    throw new JavaEditorialApiError("EDITORIAL_API_UNAVAILABLE", 503, "The Java editorial API URL is not configured.");
  }

  let baseUrl: URL;
  try {
    baseUrl = new URL(configuredBaseUrl);
  } catch {
    throw new JavaEditorialApiError("EDITORIAL_API_CONFIGURATION_INVALID", 503, "The Java editorial API URL is invalid.");
  }
  if (baseUrl.username || baseUrl.password || baseUrl.search || baseUrl.hash) {
    throw new JavaEditorialApiError("EDITORIAL_API_CONFIGURATION_INVALID", 503, "The Java editorial API URL must not contain credentials, query parameters or fragments.");
  }
  if (process.env.NODE_ENV === "production" && baseUrl.protocol !== "https:") {
    throw new JavaEditorialApiError("EDITORIAL_API_CONFIGURATION_INVALID", 503, "The Java editorial API must use HTTPS in production.");
  }
  if (baseUrl.protocol !== "https:" && baseUrl.hostname !== "localhost" && baseUrl.hostname !== "127.0.0.1") {
    throw new JavaEditorialApiError("EDITORIAL_API_CONFIGURATION_INVALID", 503, "HTTP is permitted only for local Java development.");
  }

  const token = await createBffServiceToken();
  const endpoint = new URL(
    "/internal/v1/publications/" + encodeURIComponent(publicationId) + "/articles",
    baseUrl,
  );
  let response: Response;
  try {
    response = await fetch(endpoint, {
      method: "POST",
      headers: {
        Authorization: "Bearer " + token,
        "Content-Type": "application/json",
        Accept: "application/json, application/problem+json",
      },
      body: JSON.stringify(request),
      cache: "no-store",
      redirect: "error",
      signal: AbortSignal.timeout(5_000),
    });
  } catch {
    throw new JavaEditorialApiError("EDITORIAL_API_UNAVAILABLE", 503, "The Java editorial service could not be reached.");
  }

  let payload: unknown;
  try {
    payload = await response.json();
  } catch {
    throw new JavaEditorialApiError("EDITORIAL_API_INVALID_RESPONSE", 502, "The Java editorial service returned an invalid response.");
  }
  if (!response.ok) {
    const error = payload as Partial<JavaEditorialApiErrorBody>;
    throw new JavaEditorialApiError(
      typeof error.code === "string" ? error.code : "EDITORIAL_API_ERROR",
      response.status,
      typeof error.message === "string" ? error.message : "The Java create-draft command failed.",
    );
  }
  return payload as JavaCreateArticleResult;
}

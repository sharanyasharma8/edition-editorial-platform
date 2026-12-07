import "server-only";
import { SignJWT, jwtVerify } from "jose";
import { cookies } from "next/headers";
import { randomBytes, scryptSync, timingSafeEqual } from "node:crypto";
import type { SessionUser, UserRole } from "@/lib/types";
import { isDemoAuthenticationAllowed, isSessionRevocationEnabled } from "@/lib/auth-policy";

const COOKIE = "edition_session";
const DEV_SECRET = "local-edition-development-secret-change-before-deployment";

function getSessionSecret() {
  const configured = process.env.SESSION_SECRET;
  if (process.env.NODE_ENV === "production" && (!configured || configured.length < 32)) {
    throw new Error("SESSION_SECRET must contain at least 32 characters in production.");
  }
  const value = configured || DEV_SECRET;
  if (value.length < 32) throw new Error("SESSION_SECRET must contain at least 32 characters.");
  return new TextEncoder().encode(value);
}


function hashPassword(password: string, salt: Buffer) {
  return scryptSync(password, salt, 64).toString("base64url");
}

export function createPasswordHash(password: string) {
  const salt = randomBytes(16);
  return `scrypt$${salt.toString("base64url")}$${hashPassword(password, salt)}`;
}

function verifyPassword(password: string, encoded: string) {
  const [algorithm, saltPart, hashPart] = encoded.split("$");
  if (algorithm !== "scrypt" || !saltPart || !hashPart) return false;
  try {
    const salt = Buffer.from(saltPart, "base64url");
    const expected = Buffer.from(hashPart, "base64url");
    const actual = Buffer.from(hashPassword(password, salt), "base64url");
    return expected.length === actual.length && timingSafeEqual(expected, actual);
  } catch {
    return false;
  }
}

export async function authenticateCredentials(email: string, password: string): Promise<SessionUser | null> {
  if (process.env.EDITION_USE_DB === "true") {
    // Database-enabled deployments fail closed: an unavailable user store must never
    // silently fall back to hard-coded demo credentials.
    const { prisma } = await import("@/lib/prisma");
    const account = await prisma.user.findUnique({ where: { email: email.toLowerCase() } });
    if (!account || !verifyPassword(password, account.passwordHash)) return null;
    return { id: account.id, email: account.email, name: account.name, role: account.role };
  }

  // Production demo identities are permitted only in the isolated Render Free
  // portfolio profile. In that profile, credentials must be supplied privately
  // by the deployment environment; no example password is a production fallback.
  if (!isDemoAuthenticationAllowed()) return null;
  const production = process.env.NODE_ENV === "production";

  const accounts = [
    {
      email: process.env.DEMO_EDITOR_EMAIL || (production ? "" : "editor@edition.studio"),
      password: process.env.DEMO_EDITOR_PASSWORD || (production ? "" : "edition-demo-pass"),
      id: "demo-editor",
      name: "Edition Editor",
      role: "EDITOR" as const,
    },
    {
      email: process.env.DEMO_AUTHOR_EMAIL || (production ? "" : "author@edition.studio"),
      password: process.env.DEMO_AUTHOR_PASSWORD || (production ? "" : "author-demo-pass"),
      id: "demo-author",
      name: "Edition Contributor",
      role: "AUTHOR" as const,
    },
  ].filter((item) => item.email.length > 0 && item.password.length > 0);
  const account = accounts.find((item) => item.email.toLowerCase() === email.toLowerCase() && item.password === password);
  return account ? { id: account.id, email: account.email, name: account.name, role: account.role } : null;
}

function isDatabaseSessionRevocationEnabled() {
  return isSessionRevocationEnabled();
}

async function verifySessionToken(token: string) {
  return jwtVerify(token, getSessionSecret(), { algorithms: ["HS256"] });
}

export async function createSession(user: SessionUser) {
  const revocable = isDatabaseSessionRevocationEnabled();
  const sessionId = revocable ? randomBytes(32).toString("base64url") : undefined;
  const expiresAt = new Date(Date.now() + 8 * 60 * 60 * 1000);
  const store = await cookies();
  let previousSessionId: string | undefined;

  if (revocable) {
    const previousToken = store.get(COOKIE)?.value;
    if (previousToken) {
      try {
        const { payload } = await verifySessionToken(previousToken);
        if (payload.id === user.id && typeof payload.sid === "string") {
          previousSessionId = payload.sid;
        }
      } catch {
        // An invalid or expired prior cookie is not a source of authority.
      }
    }
  }

  const builder = new SignJWT({ ...user, ...(sessionId ? { sid: sessionId } : {}) })
    .setProtectedHeader({ alg: "HS256" })
    .setIssuedAt()
    .setExpirationTime("8h");
  const token = await builder.sign(getSessionSecret());

  if (revocable && sessionId) {
    const { prisma } = await import("@/lib/prisma");
    await prisma.$transaction(async (tx) => {
      let rotatedFromSessionId: string | null = null;
      if (previousSessionId) {
        const revoked = await tx.$executeRawUnsafe(
          'UPDATE "UserSession" SET "revokedAt" = COALESCE("revokedAt", CURRENT_TIMESTAMP) WHERE "id" = $1 AND "userId" = $2 AND "revokedAt" IS NULL',
          previousSessionId,
          user.id,
        );
        if (revoked === 1) rotatedFromSessionId = previousSessionId;
      }
      await tx.$executeRawUnsafe(
        'INSERT INTO "UserSession" ("id", "userId", "expiresAt", "rotatedFromSessionId") VALUES ($1, $2, $3, $4)',
        sessionId,
        user.id,
        expiresAt,
        rotatedFromSessionId,
      );
    });
  }

  store.set(COOKIE, token, {
    httpOnly: true,
    secure: process.env.COOKIE_SECURE === "true" || (process.env.NODE_ENV === "production" && process.env.COOKIE_SECURE !== "false"),
    sameSite: "lax",
    path: "/",
    maxAge: 60 * 60 * 8,
  });
}

export async function getSession(): Promise<SessionUser | null> {
  const token = (await cookies()).get(COOKIE)?.value;
  if (!token) return null;
  try {
    const { payload } = await verifySessionToken(token);
    if (
      typeof payload.id !== "string" ||
      typeof payload.email !== "string" ||
      typeof payload.name !== "string" ||
      !["AUTHOR", "EDITOR", "ADMIN"].includes(String(payload.role))
    ) return null;

    if (isDatabaseSessionRevocationEnabled()) {
      if (typeof payload.sid !== "string" || payload.sid.length < 32 || payload.sid.length > 128) {
        return null;
      }
      const { prisma } = await import("@/lib/prisma");
      const activeSessions = await prisma.$queryRawUnsafe<Array<{ id: string }>>(
        'SELECT "id" FROM "UserSession" WHERE "id" = $1 AND "userId" = $2 AND "revokedAt" IS NULL AND "expiresAt" > CURRENT_TIMESTAMP LIMIT 1',
        payload.sid,
        payload.id,
      );
      if (activeSessions.length !== 1) return null;
    }

    return {
      id: payload.id,
      email: payload.email,
      name: payload.name,
      role: payload.role as UserRole,
    };
  } catch {
    // Fail closed on JWT errors and session-store outages. Never accept a
    // database-backed token when its revocation status cannot be confirmed.
    return null;
  }
}

export async function clearSession() {
  const store = await cookies();
  const token = store.get(COOKIE)?.value;
  let revocationError: unknown;

  if (token) {
    try {
      if (isDatabaseSessionRevocationEnabled()) {
        const { payload } = await verifySessionToken(token);
        if (typeof payload.sid === "string") {
          const { prisma } = await import("@/lib/prisma");
          await prisma.$executeRawUnsafe(
            'UPDATE "UserSession" SET "revokedAt" = COALESCE("revokedAt", CURRENT_TIMESTAMP) WHERE "id" = $1 AND "revokedAt" IS NULL',
            payload.sid,
          );
        }
      }
    } catch (error) {
      revocationError = error;
    }
  }

  store.delete(COOKIE);
  if (revocationError) {
    throw new Error("The session cookie was cleared, but database revocation could not be confirmed.");
  }
}
export function canPublish(role: UserRole) {
  return role === "EDITOR" || role === "ADMIN";
}

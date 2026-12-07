import "server-only";
import { createHmac } from "node:crypto";
import Redis from "ioredis";

let redis: Redis | null | undefined;
const localWindows = new Map<string, { count: number; resetAt: number }>();

function getRedis() {
  if (redis !== undefined) return redis;
  if (!process.env.REDIS_URL) return (redis = null);
  try {
    redis = new Redis(process.env.REDIS_URL, {
      lazyConnect: true,
      maxRetriesPerRequest: 1,
      connectTimeout: 800,
      enableOfflineQueue: false,
    });
    // Without a listener ioredis logs "Unhandled error event" on every failed reconnect.
    redis.on("error", () => undefined);
  } catch {
    redis = null;
  }
  return redis;
}

async function connect(client: Redis) {
  if (client.status === "wait" || client.status === "end") await client.connect();
}

export async function cached<T>(key: string, ttlSeconds: number, load: () => Promise<T>): Promise<T> {
  const client = getRedis();
  if (client) {
    try {
      await connect(client);
      const existing = await client.get(key);
      if (existing) return JSON.parse(existing) as T;
      const result = await load();
      await client.set(key, JSON.stringify(result), "EX", ttlSeconds);
      return result;
    } catch (error) {
      console.warn("[edition] Redis unavailable; bypassing cache.", error);
    }
  }
  return load();
}

export interface RateLimitResult {
  allowed: boolean;
  remaining: number;
  retryAfterSeconds: number;
  unavailable?: boolean;
}

function fingerprintRateLimitKey(key: string): string {
  const secret = process.env.RATE_LIMIT_HASH_SECRET || process.env.SESSION_SECRET;
  if (process.env.NODE_ENV === "production" && (!secret || secret.length < 32)) {
    throw new Error("A stable 32-character session or rate-limit hash secret is required.");
  }
  return createHmac("sha256", secret || "edition-local-rate-limit-key")
    .update(key, "utf8")
    .digest("hex");
}

async function consumePostgresRateLimit(
  key: string,
  limit: number,
  windowSeconds: number,
): Promise<RateLimitResult> {
  try {
    const { prisma } = await import("@/lib/prisma");
    const bucket = await prisma.$transaction(async (tx) => {
      const rows = await tx.$queryRaw<Array<{ count: number; retryAfterSeconds: number }>>`
        INSERT INTO "RateLimitBucket" ("key", "count", "windowStartedAt", "expiresAt")
        VALUES (
          ${key},
          1,
          CURRENT_TIMESTAMP,
          CURRENT_TIMESTAMP + (${windowSeconds} * INTERVAL '1 second')
        )
        ON CONFLICT ("key") DO UPDATE
        SET
          "count" = CASE
            WHEN "RateLimitBucket"."expiresAt" <= CURRENT_TIMESTAMP THEN 1
            ELSE "RateLimitBucket"."count" + 1
          END,
          "windowStartedAt" = CASE
            WHEN "RateLimitBucket"."expiresAt" <= CURRENT_TIMESTAMP THEN CURRENT_TIMESTAMP
            ELSE "RateLimitBucket"."windowStartedAt"
          END,
          "expiresAt" = CASE
            WHEN "RateLimitBucket"."expiresAt" <= CURRENT_TIMESTAMP
              THEN CURRENT_TIMESTAMP + (${windowSeconds} * INTERVAL '1 second')
            ELSE "RateLimitBucket"."expiresAt"
          END
        RETURNING
          "count",
          GREATEST(1, CEIL(EXTRACT(EPOCH FROM ("expiresAt" - CURRENT_TIMESTAMP))))::integer
            AS "retryAfterSeconds"
      `;
      // Opportunistic expiry cleanup keeps the table bounded without a paid
      // Redis service or a separate scheduled worker.
      await tx.$executeRaw`
        DELETE FROM "RateLimitBucket"
        WHERE "key" IN (
          SELECT "key"
          FROM "RateLimitBucket"
          WHERE "expiresAt" <= CURRENT_TIMESTAMP AND "key" <> ${key}
          ORDER BY "expiresAt"
          LIMIT 100
        )
      `;
      return rows[0];
    });

    if (!bucket) throw new Error("PostgreSQL did not return a rate-limit bucket.");
    const count = Number(bucket.count);
    const retryAfterSeconds = Math.max(1, Number(bucket.retryAfterSeconds) || windowSeconds);
    return {
      allowed: count <= limit,
      remaining: Math.max(0, limit - count),
      retryAfterSeconds,
    };
  } catch (error) {
    console.warn("[edition] PostgreSQL rate limiter unavailable.", error);
    return { allowed: false, remaining: 0, retryAfterSeconds: windowSeconds, unavailable: true };
  }
}

/** Prefer shared Redis; use shared PostgreSQL buckets when Redis is not provisioned. */
export async function consumeRateLimit(
  key: string,
  limit: number,
  windowSeconds: number,
): Promise<RateLimitResult> {
  let storageKey: string;
  try {
    storageKey = fingerprintRateLimitKey(key);
  } catch (error) {
    console.error("[edition] Rate-limit key protection is not configured.", error);
    return { allowed: false, remaining: 0, retryAfterSeconds: windowSeconds, unavailable: true };
  }

  const client = getRedis();
  const allowLocalFallback = process.env.NODE_ENV !== "production" || process.env.ENABLE_DEMO_AUTH === "true";
  if (client) {
    try {
      await connect(client);
      const result = await client.eval(
        "local count = redis.call('INCR', KEYS[1]); if count == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]); end; local ttl = redis.call('TTL', KEYS[1]); return {count, ttl}",
        1,
        `edition:ratelimit:${storageKey}`,
        String(windowSeconds),
      ) as [number, number];
      return {
        allowed: result[0] <= limit,
        remaining: Math.max(0, limit - result[0]),
        retryAfterSeconds: Math.max(1, Number(result[1]) || windowSeconds),
      };
    } catch (error) {
      console.warn("[edition] Redis rate limiter unavailable.", error);
      if (process.env.NODE_ENV === "production" && process.env.EDITION_USE_DB === "true") {
        return consumePostgresRateLimit(storageKey, limit, windowSeconds);
      }
      if (!allowLocalFallback) return { allowed: false, remaining: 0, retryAfterSeconds: windowSeconds, unavailable: true };
    }
  } else if (process.env.NODE_ENV === "production" && process.env.EDITION_USE_DB === "true") {
    return consumePostgresRateLimit(storageKey, limit, windowSeconds);
  } else if (!allowLocalFallback) {
    return { allowed: false, remaining: 0, retryAfterSeconds: windowSeconds, unavailable: true };
  }

  const now = Date.now();
  const current = localWindows.get(key);
  const window = !current || current.resetAt <= now
    ? { count: 0, resetAt: now + windowSeconds * 1000 }
    : current;
  window.count += 1;
  localWindows.set(key, window);
  if (localWindows.size > 2_000) {
    for (const [storedKey, value] of localWindows) {
      if (value.resetAt <= now) localWindows.delete(storedKey);
    }
  }
  return {
    allowed: window.count <= limit,
    remaining: Math.max(0, limit - window.count),
    retryAfterSeconds: Math.max(1, Math.ceil((window.resetAt - now) / 1000)),
  };
}

export async function invalidateEditorialCache() {
  const client = getRedis();
  if (!client) return;
  try {
    await connect(client);
    // SCAN avoids Redis' blocking KEYS command as the editorial cache grows.
    let cursor = "0";
    do {
      const [nextCursor, keys] = await client.scan(
        cursor,
        "MATCH",
        "graphql:edition:*",
        "COUNT",
        "100",
      );
      cursor = nextCursor;
      if (keys.length) await client.del(...keys);
    } while (cursor !== "0");
  } catch (error) {
    console.warn("[edition] Cache invalidation skipped.", error);
  }
}

/** Redis is optional; PostgreSQL-backed rate limiting is available when DB mode is enabled. */
export async function checkRedisConnection(): Promise<boolean> {
  if (!process.env.REDIS_URL) {
    return process.env.NODE_ENV !== "production" || process.env.EDITION_USE_DB === "true";
  }
  const client = getRedis();
  if (!client) return false;
  try {
    await connect(client);
    return (await client.ping()) === "PONG";
  } catch {
    return false;
  }
}

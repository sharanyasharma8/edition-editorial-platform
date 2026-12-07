import { NextResponse } from "next/server";
import { checkRedisConnection } from "@/lib/cache";

export const runtime = "nodejs";
export const dynamic = "force-dynamic";

export async function GET() {
  const freeDemo = process.env.RENDER_FREE_DEMO === "true";
  const skippedDependencies: string[] = [];
  const checks: Record<string, boolean> = { web: true, database: true, redis: true, ai: true };

  if (process.env.EDITION_USE_DB === "true") {
    try {
      const { prisma } = await import("@/lib/prisma");
      await prisma.$queryRaw`SELECT 1`;
    } catch (error) {
      console.error("[edition] Readiness database check failed.", error);
      checks.database = false;
    }
  } else if (freeDemo) {
    skippedDependencies.push("database");
  } else if (process.env.NODE_ENV === "production") {
    checks.database = false;
  }

  if (freeDemo && !process.env.REDIS_URL) {
    skippedDependencies.push("redis");
  } else if (!process.env.REDIS_URL && process.env.EDITION_USE_DB === "true") {
    // Redis is an optional cache in the durable profile. Login rate limits
    // use shared PostgreSQL buckets when no Redis service is provisioned.
    checks.redis = true;
    skippedDependencies.push("redis-cache (PostgreSQL rate-limit fallback)");
  } else {
    const redisHealthy = await checkRedisConnection();
    if (!redisHealthy && process.env.EDITION_USE_DB === "true") {
      // Redis only accelerates caches. The database-backed limiter remains
      // available, so a missing cache must not make the whole app unready.
      checks.redis = true;
      skippedDependencies.push("redis-cache (PostgreSQL rate-limit fallback)");
    } else {
      checks.redis = redisHealthy;
    }
  }

  if (process.env.AI_SERVICE_URL) {
    try {
      const aiHealth = await fetch(new URL("/v1/health", process.env.AI_SERVICE_URL), {
        cache: "no-store",
        signal: AbortSignal.timeout(1_200),
      });
      checks.ai = aiHealth.ok;
    } catch {
      checks.ai = false;
    }
  } else if ((freeDemo || (process.env.AI_PROVIDER || "demo").toLowerCase() === "demo")) {
    // Local deterministic demo suggestions do not require the Python sidecar.
    skippedDependencies.push("ai-service");
  } else if (process.env.NODE_ENV === "production") {
    checks.ai = false;
  }

  const ready = Object.values(checks).every(Boolean);
  return NextResponse.json({
    status: ready ? "ok" : "not_ready",
    service: "edition-web",
    profile: freeDemo ? "render-free-demo" : "standard",
    checks,
    skippedDependencies,
    timestamp: new Date().toISOString(),
  }, {
    status: ready ? 200 : 503,
    headers: { "Cache-Control": "no-store", "X-Content-Type-Options": "nosniff" },
  });
}

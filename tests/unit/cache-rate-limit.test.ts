import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const mocks = vi.hoisted(() => ({
  transaction: vi.fn(),
  query: vi.fn(),
  execute: vi.fn(),
}));

vi.mock("@/lib/prisma", () => ({
  prisma: {
    $transaction: mocks.transaction,
  },
}));

import { consumeRateLimit } from "@/lib/cache";

describe("PostgreSQL-backed production rate limiting", () => {
  beforeEach(() => {
    vi.stubEnv("NODE_ENV", "production");
    vi.stubEnv("EDITION_USE_DB", "true");
    vi.stubEnv("REDIS_URL", "");
    vi.stubEnv("ENABLE_DEMO_AUTH", "false");
    mocks.transaction.mockImplementation((
      callback: (tx: { $queryRaw: typeof mocks.query; $executeRaw: typeof mocks.execute }) => Promise<unknown>,
    ) => callback({ $queryRaw: mocks.query, $executeRaw: mocks.execute }));
    mocks.query.mockResolvedValue([{ count: 1, retryAfterSeconds: 60 }]);
    mocks.execute.mockResolvedValue(0);
  });

  afterEach(() => {
    vi.unstubAllEnvs();
    vi.clearAllMocks();
  });

  it("uses a shared database bucket when Redis is not configured", async () => {
    const result = await consumeRateLimit("login:client", 3, 60);

    expect(result).toMatchObject({ allowed: true, remaining: 2, retryAfterSeconds: 60 });
    expect(result.unavailable).toBeUndefined();
    expect(mocks.transaction).toHaveBeenCalledOnce();
    expect(mocks.query).toHaveBeenCalledOnce();
    expect(mocks.execute).toHaveBeenCalledOnce();
  });

  it("rejects requests after the configured database-backed limit", async () => {
    mocks.query.mockResolvedValue([{ count: 4, retryAfterSeconds: 45 }]);

    const result = await consumeRateLimit("login:client", 3, 60);

    expect(result).toMatchObject({ allowed: false, remaining: 0, retryAfterSeconds: 45 });
    expect(result.unavailable).toBeUndefined();
  });

  it("fails closed when PostgreSQL rate-limit storage is unavailable", async () => {
    mocks.transaction.mockRejectedValue(new Error("database unavailable"));

    const result = await consumeRateLimit("login:client", 3, 60);

    expect(result).toMatchObject({ allowed: false, remaining: 0, retryAfterSeconds: 60, unavailable: true });
  });
});

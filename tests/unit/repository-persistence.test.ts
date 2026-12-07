import { afterEach, describe, expect, it, vi } from "vitest";

afterEach(() => {
  vi.unstubAllEnvs();
  vi.resetModules();
});

describe("editorial persistence mode", () => {
  it("allows local JSON persistence during development", async () => {
    vi.stubEnv("NODE_ENV", "development");
    vi.stubEnv("EDITION_USE_DB", "false");
    vi.stubEnv("RENDER_FREE_DEMO", "false");

    const repository = await import("@/lib/repository");
    await expect(repository.getCmsArticles()).resolves.toBeInstanceOf(Array);
  });

  it("allows local JSON persistence only for the explicit Render demo profile in production", async () => {
    vi.stubEnv("NODE_ENV", "production");
    vi.stubEnv("EDITION_USE_DB", "false");
    vi.stubEnv("RENDER_FREE_DEMO", "true");

    const repository = await import("@/lib/repository");
    await expect(repository.getCmsArticles()).resolves.toBeInstanceOf(Array);
  });

  it("fails closed when a production deployment is not configured for PostgreSQL or the explicit demo profile", async () => {
    vi.stubEnv("NODE_ENV", "production");
    vi.stubEnv("EDITION_USE_DB", "false");
    vi.stubEnv("RENDER_FREE_DEMO", "false");

    const repository = await import("@/lib/repository");
    await expect(repository.getCmsArticles()).rejects.toThrow(
      "Durable PostgreSQL storage is required in production.",
    );
  });

  it("fails closed when PostgreSQL mode is enabled without a database URL", async () => {
    vi.stubEnv("NODE_ENV", "production");
    vi.stubEnv("EDITION_USE_DB", "true");
    vi.stubEnv("DATABASE_URL", "");

    const repository = await import("@/lib/repository");
    await expect(repository.getCmsArticles()).rejects.toThrow(
      "DATABASE_URL is required when EDITION_USE_DB=true.",
    );
  });
});

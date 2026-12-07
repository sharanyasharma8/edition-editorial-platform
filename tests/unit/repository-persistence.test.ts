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

  it("allows JSON only as a read-only input during Next production static generation", async () => {
    vi.stubEnv("NODE_ENV", "production");
    vi.stubEnv("EDITION_USE_DB", "false");
    vi.stubEnv("RENDER_FREE_DEMO", "false");
    vi.stubEnv("NEXT_PHASE", "phase-production-build");

    const repository = await import("@/lib/repository");
    await expect(repository.getCmsArticles()).resolves.toBeInstanceOf(Array);
  });

  it("does not allow production build-time writes to fall back to local JSON", async () => {
    vi.stubEnv("NODE_ENV", "production");
    vi.stubEnv("EDITION_USE_DB", "false");
    vi.stubEnv("RENDER_FREE_DEMO", "false");
    vi.stubEnv("NEXT_PHASE", "phase-production-build");

    const repository = await import("@/lib/repository");
    await expect(repository.createArticle({
      title: "Build-time write should fail",
      dek: "This is not an allowed production build mutation.",
      brand: "edit",
      category: "Culture",
      body: "An attempted local write during production build must be rejected.",
    }, "build-test")).rejects.toThrow(
      "Durable PostgreSQL storage is required in production.",
    );
  });

  it("uses checked-in content for explicitly opted-in read-only database builds", async () => {
    vi.stubEnv("NODE_ENV", "production");
    vi.stubEnv("EDITION_USE_DB", "true");
    vi.stubEnv("EDITION_BUILD_READ_SEED", "true");
    vi.stubEnv("DATABASE_URL", "");
    vi.stubEnv("NEXT_PHASE", "phase-production-build");

    const repository = await import("@/lib/repository");
    await expect(repository.getCmsArticles()).resolves.toBeInstanceOf(Array);
  });

  it("does not allow writes to use the build-time seed fallback", async () => {
    vi.stubEnv("NODE_ENV", "production");
    vi.stubEnv("EDITION_USE_DB", "true");
    vi.stubEnv("EDITION_BUILD_READ_SEED", "true");
    vi.stubEnv("DATABASE_URL", "");
    vi.stubEnv("NEXT_PHASE", "phase-production-build");

    const repository = await import("@/lib/repository");
    await expect(repository.createArticle({
      title: "Build-time write must fail",
      dek: "This write must not use the static seed fallback.",
      brand: "edit",
      category: "Culture",
      body: "Production build-time reads can use seeds, but writes require PostgreSQL.",
    }, "build-test")).rejects.toThrow(
      "DATABASE_URL is required when EDITION_USE_DB=true.",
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

import "server-only";

export interface JavaPublishedAuthor {
  name: string;
  slug: string;
  role: string;
  bio: string;
  avatar: string;
}

export interface JavaPublishedGalleryImage {
  src: string;
  alt: string;
  credit: string;
}

export interface JavaPublishedArticle {
  id: string;
  slug: string;
  brand: string;
  title: string;
  dek: string;
  category: string;
  tags: string[];
  galleryImages: JavaPublishedGalleryImage[];
  heroImage: string;
  heroAlt: string;
  imageCredit: string;
  author: JavaPublishedAuthor;
  publishedAt: string;
  updatedAt: string;
  readMinutes: number;
  featured: boolean;
  status: "PUBLISHED";
  body: string;
}

export interface JavaPublishedArticlePage {
  items: JavaPublishedArticle[];
  publicationEpoch: number;
}

export interface JavaPublishedArticleFilters {
  category?: string;
  tag?: string;
  query?: string;
  limit?: number;
  offset?: number;
}

function getJavaReaderBaseUrl(): URL {
  const configured = process.env.EDITION_EDITORIAL_API_URL;
  if (!configured) throw new Error("The Java editorial API URL is not configured.");

  let baseUrl: URL;
  try {
    baseUrl = new URL(configured);
  } catch {
    throw new Error("The Java editorial API URL is invalid.");
  }

  if (baseUrl.username || baseUrl.password || baseUrl.search || baseUrl.hash) {
    throw new Error("The Java editorial API URL must not contain credentials, query parameters or fragments.");
  }
  if (process.env.NODE_ENV === "production" && baseUrl.protocol !== "https:") {
    throw new Error("The Java editorial API must use HTTPS in production.");
  }
  if (baseUrl.protocol !== "https:" && baseUrl.hostname !== "localhost" && baseUrl.hostname !== "127.0.0.1") {
    throw new Error("HTTP is permitted only for local Java development.");
  }
  return baseUrl;
}

function articlePath(publicationSlug: string, articleSlug?: string) {
  const base = "/public/v1/publications/" + encodeURIComponent(publicationSlug) + "/articles";
  return articleSlug === undefined ? base : base + "/" + encodeURIComponent(articleSlug);
}

async function readJson<T>(response: Response): Promise<T> {
  if (!response.ok) {
    throw new Error("The Java reader returned HTTP " + response.status + ".");
  }
  try {
    return await response.json() as T;
  } catch {
    throw new Error("The Java reader returned an invalid JSON response.");
  }
}

export async function listPublishedArticlesFromJava(
  publicationSlug: string,
  filters: JavaPublishedArticleFilters = {},
): Promise<JavaPublishedArticlePage> {
  if (!publicationSlug.trim()) throw new Error("A publication slug is required.");
  const baseUrl = getJavaReaderBaseUrl();
  const endpoint = new URL(articlePath(publicationSlug), baseUrl);
  if (filters.category) endpoint.searchParams.set("category", filters.category);
  if (filters.tag) endpoint.searchParams.set("tag", filters.tag);
  if (filters.query) endpoint.searchParams.set("q", filters.query.slice(0, 120));
  if (filters.limit !== undefined) endpoint.searchParams.set("limit", String(filters.limit));
  if (filters.offset !== undefined) endpoint.searchParams.set("offset", String(filters.offset));

  let response: Response;
  try {
    response = await fetch(endpoint, {
      method: "GET",
      headers: { Accept: "application/json" },
      cache: "no-store",
      redirect: "error",
      signal: AbortSignal.timeout(5_000),
    });
  } catch {
    throw new Error("The Java editorial reader is temporarily unavailable.");
  }
  const page = await readJson<JavaPublishedArticlePage>(response);
  if (!Array.isArray(page.items) || typeof page.publicationEpoch !== "number") {
    throw new Error("The Java reader returned an invalid article page.");
  }
  return page;
}

export async function getPublishedArticleFromJava(
  publicationSlug: string,
  articleSlug: string,
): Promise<JavaPublishedArticle | null> {
  if (!publicationSlug.trim() || !articleSlug.trim()) {
    throw new Error("Publication and article slugs are required.");
  }
  const baseUrl = getJavaReaderBaseUrl();
  const endpoint = new URL(articlePath(publicationSlug, articleSlug), baseUrl);

  let response: Response;
  try {
    response = await fetch(endpoint, {
      method: "GET",
      headers: { Accept: "application/json" },
      cache: "no-store",
      redirect: "error",
      signal: AbortSignal.timeout(5_000),
    });
  } catch {
    throw new Error("The Java editorial reader is temporarily unavailable.");
  }
  if (response.status === 404) return null;
  return readJson<JavaPublishedArticle>(response);
}

/**
 * The Java reader can be enabled only on the durable PostgreSQL profile.
 * The Render Free demo remains on its existing local JSON/Prisma reader.
 */
export function isJavaReaderEnabled(
  enabled = process.env.EDITION_JAVA_READER_ENABLED,
  databaseEnabled = process.env.EDITION_USE_DB,
  apiUrl = process.env.EDITION_EDITORIAL_API_URL,
): boolean {
  if (enabled !== "true") return false;
  if (databaseEnabled !== "true") {
    throw new Error("The Java reader requires EDITION_USE_DB=true.");
  }
  if (!apiUrl) {
    throw new Error("EDITION_EDITORIAL_API_URL is required when the Java reader is enabled.");
  }
  return true;
}

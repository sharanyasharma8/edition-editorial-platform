package com.edition.editorial.commands;

/**
 * Server-authenticated actor context.
 *
 * This value must be constructed from a verified session/service principal by
 * the future Java authentication adapter. It must never be bound from a
 * browser request body or trusted merely because a caller supplied a user ID.
 */
public record VerifiedEditorialActor(String userId) {
}

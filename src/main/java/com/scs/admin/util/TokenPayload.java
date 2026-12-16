package com.scs.admin.util;

/**
 * The encrypted part of a session token.
 *
 * Old format (legacy):  issuedAt/expiresAt/mobile
 * New format:           issuedAt/expiresAt/mobile/hierarchyId
 *
 * The plain-text prefix of the token header (hierarchyId|salt|iv|cipher) is what the rest of the code uses to
 * decide who the caller is. Because the hierarchy id is now also inside the encrypted part, AESFilter can check
 * that the two are the same, so a prefix edited by the caller no longer works.
 */
public final class TokenPayload {

    /**
     * Request attribute set by AESFilter: TRUE when the token carried a hierarchy id that matched the prefix
     * (so the caller identity can be trusted), FALSE for a legacy token. APIs that act on the identity of the
     * caller (Employee Management) refuse a legacy token.
     */
    public static final String BOUND_REQUEST_ATTRIBUTE = "scs.token.hierarchyBound";

    private TokenPayload() {
    }

    /** hierarchyId is null for a legacy token. */
    public record Parsed(long issuedAt, long expiresAt, String mobile, String hierarchyId) {
        public boolean isLegacy() {
            return hierarchyId == null;
        }
    }

    public static String build(long issuedAt, long expiresAt, String mobile, String hierarchyId) {
        if (hierarchyId == null || hierarchyId.isBlank()) {
            throw new IllegalArgumentException("hierarchyId is required in a token");
        }
        return issuedAt + "/" + expiresAt + "/" + mobile + "/" + hierarchyId;
    }

    public static Parsed parse(String decrypted) {
        if (decrypted == null || decrypted.isBlank()) {
            throw new IllegalArgumentException("Empty token payload");
        }
        String[] parts = decrypted.split("/");
        if (parts.length < 3) {
            throw new IllegalArgumentException("Invalid token payload");
        }
        try {
            long issuedAt = Long.parseLong(parts[0]);
            long expiresAt = Long.parseLong(parts[1]);
            String hierarchyId = parts.length >= 4 && !parts[3].isBlank() ? parts[3] : null;
            return new Parsed(issuedAt, expiresAt, parts[2], hierarchyId);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid token payload");
        }
    }
}

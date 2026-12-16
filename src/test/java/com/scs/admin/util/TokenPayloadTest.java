package com.scs.admin.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TokenPayloadTest {

    @Test
    void newTokensCarryTheHierarchyId() {
        String payload = TokenPayload.build(1000L, 2000L, "9876543210", "SCS-AD-001");
        assertEquals("1000/2000/9876543210/SCS-AD-001", payload);

        TokenPayload.Parsed parsed = TokenPayload.parse(payload);
        assertEquals(1000L, parsed.issuedAt());
        assertEquals(2000L, parsed.expiresAt());
        assertEquals("9876543210", parsed.mobile());
        assertEquals("SCS-AD-001", parsed.hierarchyId());
        assertFalse(parsed.isLegacy());
    }

    @Test
    void oldTokensWithoutAHierarchyIdAreRecognisedAsLegacy() {
        TokenPayload.Parsed parsed = TokenPayload.parse("1000/2000/9876543210");
        assertTrue(parsed.isLegacy());
        assertNull(parsed.hierarchyId());
    }

    @Test
    void aBuildWithoutAHierarchyIdIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> TokenPayload.build(1L, 2L, "9876543210", null));
        assertThrows(IllegalArgumentException.class, () -> TokenPayload.build(1L, 2L, "9876543210", " "));
    }

    @Test
    void brokenPayloadsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> TokenPayload.parse(null));
        assertThrows(IllegalArgumentException.class, () -> TokenPayload.parse(""));
        assertThrows(IllegalArgumentException.class, () -> TokenPayload.parse("1000/2000"));
        assertThrows(IllegalArgumentException.class, () -> TokenPayload.parse("abc/2000/9876543210"));
    }
}

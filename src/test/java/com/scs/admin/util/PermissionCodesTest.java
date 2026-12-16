package com.scs.admin.util;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PermissionCodesTest {

    @Test
    void parseIgnoresBlanksAndDuplicates() {
        assertEquals(List.of("0101", "0102"), List.copyOf(PermissionCodes.parse(" 0101, 0102,,0101 ")));
        assertTrue(PermissionCodes.parse((String) null).isEmpty());
        assertTrue(PermissionCodes.parse("  ").isEmpty());
    }

    @Test
    void onlyFourDigitCodesAreValid() {
        assertTrue(PermissionCodes.isValid("0102"));
        assertFalse(PermissionCodes.isValid("102"));
        assertFalse(PermissionCodes.isValid("01020"));
        assertFalse(PermissionCodes.isValid("01a2"));
        assertFalse(PermissionCodes.isValid(null));
        assertEquals(List.of("12", "abcd"), PermissionCodes.invalid(List.of("0102", "12", "abcd")));
    }

    @Test
    void joinSortsAndRemovesDuplicates() {
        assertEquals("0101,0201,0305", PermissionCodes.join(List.of("0305", "0101", "0201", "0101")));
    }

    @Test
    void effectivePermissionsArePresetMinusRemovedPlusExtra() {
        Set<String> result = PermissionCodes.effective(
                List.of("0101", "0102", "0103"), List.of("0201"), List.of("0102"));
        assertEquals(Set.of("0101", "0103", "0201"), result);
    }

    @Test
    void menuPartIsTheFirstTwoDigits() {
        assertEquals("04", PermissionCodes.menuOf("0407"));
    }
}

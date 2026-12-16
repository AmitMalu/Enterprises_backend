package com.scs.admin.util;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Menu permission codes as the admin portal uses them: 4 digits, menu (2) + sub-menu (2), for example "0102".
 * Stored as a comma separated string. This class only handles the format; which code is which menu is decided
 * by the position of the menu in the portal sidebar.
 */
public final class PermissionCodes {

    private static final Pattern CODE = Pattern.compile("^\\d{4}$");

    private PermissionCodes() {
    }

    public static boolean isValid(String code) {
        return code != null && CODE.matcher(code).matches();
    }

    /** "0101, 0102,,0101" -> [0101, 0102]; blank-safe, order of first appearance kept. */
    public static Set<String> parse(String csv) {
        Set<String> out = new LinkedHashSet<>();
        if (csv == null || csv.isBlank()) {
            return out;
        }
        for (String part : csv.split(",")) {
            String code = part.trim();
            if (!code.isEmpty()) {
                out.add(code);
            }
        }
        return out;
    }

    public static Set<String> parse(Collection<String> codes) {
        Set<String> out = new LinkedHashSet<>();
        if (codes != null) {
            for (String c : codes) {
                if (c != null && !c.trim().isEmpty()) {
                    out.add(c.trim());
                }
            }
        }
        return out;
    }

    /** The codes in the list that are not 4 digits. */
    public static List<String> invalid(Collection<String> codes) {
        return codes.stream().filter(c -> !isValid(c)).toList();
    }

    /** The two-digit menu part of a code. */
    public static String menuOf(String code) {
        return code.substring(0, 2);
    }

    /** Sorted, comma separated, no duplicates: the form that is stored. */
    public static String join(Collection<String> codes) {
        return String.join(",", new TreeSet<>(codes));
    }

    /** (preset - removed) + extra. */
    public static Set<String> effective(Collection<String> preset, Collection<String> extra, Collection<String> removed) {
        Set<String> result = new LinkedHashSet<>(preset);
        result.removeAll(removed);
        result.addAll(extra);
        return result;
    }
}

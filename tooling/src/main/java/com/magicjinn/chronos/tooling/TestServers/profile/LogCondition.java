package com.magicjinn.chronos.tooling.TestServers.profile;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Declarative log matchers for test set stages. Parsed from JSON maps
 * ({@code anyLogContains}, {@code anyMarkerGroups}, {@code all}, {@code not}).
 */
public final class LogCondition {
    private final List<String> anyLogContains;
    private final List<String> anyMarkerGroups;
    private final List<LogCondition> all;
    private final LogCondition not;

    private LogCondition(
            List<String> anyLogContains,
            List<String> anyMarkerGroups,
            List<LogCondition> all,
            LogCondition not) {
        this.anyLogContains = anyLogContains == null ? List.of() : List.copyOf(anyLogContains);
        this.anyMarkerGroups = anyMarkerGroups == null ? List.of() : List.copyOf(anyMarkerGroups);
        this.all = all == null ? List.of() : List.copyOf(all);
        this.not = not;
    }

    /**
     * {@code null} when the JSON field is absent or empty (optional stage
     * conditions).
     */
    public static LogCondition parse(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        if (raw.containsKey("not")) {
            LogCondition inner = parse(castMap(raw.get("not")));
            if (inner == null)
                return null;

            return new LogCondition(null, null, null, inner);
        }
        if (raw.containsKey("all")) {
            List<LogCondition> children = new ArrayList<>();
            for (Object item : list(raw.get("all"))) {
                LogCondition child = parse(castMap(item));
                if (child != null)
                    children.add(child);
            }
            if (children.isEmpty())
                return null;

            return new LogCondition(null, null, children, null);
        }
        List<String> phrases = strList(raw.get("anyLogContains"));
        List<String> groups = strList(raw.get("anyMarkerGroups"));
        if (phrases.isEmpty() && groups.isEmpty())
            return null;

        return new LogCondition(phrases, groups, null, null);
    }

    public boolean matchesLine(String line, MarkersCatalog markers) {
        if (not != null) {
            return !not.matchesLine(line, markers);
        }
        if (!all.isEmpty()) {
            for (LogCondition child : all) {
                if (!child.matchesLine(line, markers)) {
                    return false;
                }
            }
            return true;
        }
        if (!anyLogContains.isEmpty() && MarkersCatalog.lineMatchesAny(line, anyLogContains)) {
            return true;
        }
        if (!anyMarkerGroups.isEmpty() && markers.lineMatchesAnyGroup(line, anyMarkerGroups)) {
            return true;
        }
        // Empty leaf never matches a line. Vacuous success is only for satisfiedSince.
        return false;
    }

    /** True when any buffered line since {@code sinceIndex} satisfies this condition. */
    public boolean matchesAnyLineSince(List<String> lines, int sinceIndex, MarkersCatalog markers) {
        for (int i = sinceIndex; i < lines.size(); i++) {
            if (matchesLine(lines.get(i), markers)) {
                return true;
            }
        }
        return false;
    }

    /** Stage success/complete evaluation against lines accumulated since a stage began. */
    public boolean satisfiedSince(List<String> lines, int sinceIndex, MarkersCatalog markers) {
        if (not != null) {
            for (int i = sinceIndex; i < lines.size(); i++) {
                if (not.matchesLine(lines.get(i), markers)) {
                    return false;
                }
            }
            return true;
        }
        if (!all.isEmpty()) {
            for (LogCondition child : all) {
                if (!child.satisfiedSince(lines, sinceIndex, markers)) {
                    return false;
                }
            }
            return true;
        }
        if (!anyLogContains.isEmpty() || !anyMarkerGroups.isEmpty()) {
            return matchesAnyLineSince(lines, sinceIndex, markers);
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object value) {
        return (Map<String, Object>) Objects.requireNonNull(value, "condition map");
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object value) {
        return value == null ? List.of() : (List<Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<String> strList(Object value) {
        return value == null ? List.of() : (List<String>) value;
    }

    public static boolean containsIgnoreCase(String haystack, String needle) {
        return haystack.toLowerCase(Locale.ROOT).contains(needle.toLowerCase(Locale.ROOT));
    }
}
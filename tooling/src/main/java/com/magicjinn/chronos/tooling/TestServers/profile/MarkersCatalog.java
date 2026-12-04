package com.magicjinn.chronos.tooling.TestServers.profile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

/** Loads marker substring groups from {@code tooling/testservers/markers/}. */
public final class MarkersCatalog {
    private static final Gson GSON = new Gson();
    private final Map<String, List<String>> groups;

    public MarkersCatalog(Map<String, List<String>> groups) {
        this.groups = Map.copyOf(groups);
    }

    public static MarkersCatalog loadDefault() throws IOException {
        Path file = TestServersLayout.MARKERS_DIR.resolve("default.json");
        return load(file);
    }

    public static MarkersCatalog load(Path file) throws IOException {
        Map<String, List<String>> raw = GSON.fromJson(
                Files.readString(file),
                new TypeToken<Map<String, List<String>>>() {}.getType());
        Map<String, List<String>> normalized = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> e : raw.entrySet()) {
            normalized.put(e.getKey(), List.copyOf(e.getValue() == null ? List.of() : e.getValue()));
        }
        return new MarkersCatalog(normalized);
    }

    public List<String> resolveGroups(List<String> groupNames) {
        if (groupNames == null || groupNames.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String name : groupNames) {
            List<String> phrases = groups.get(name);
            if (phrases == null) {
                throw new IllegalArgumentException("Unknown marker group: " + name);
            }
            out.addAll(phrases);
        }
        return Collections.unmodifiableList(out);
    }

    public List<String> resolveGroups(String... groupNames) {
        return resolveGroups(List.of(groupNames));
    }

    public boolean lineMatchesAnyGroup(String line, List<String> groupNames) {
        return lineMatchesAny(line, resolveGroups(groupNames));
    }

    public static boolean lineMatchesAny(String line, List<String> phrases) {
        if (phrases.isEmpty()) {
            return false;
        }
        String hay = line.toLowerCase(Locale.ROOT);
        for (String phrase : phrases) {
            if (phrase != null && !phrase.isBlank() && hay.contains(phrase.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }
}
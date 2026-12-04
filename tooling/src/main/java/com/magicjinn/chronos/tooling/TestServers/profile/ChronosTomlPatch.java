package com.magicjinn.chronos.tooling.TestServers.profile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Small TOML patches for TestServers (boolean and quoted string values). */
public final class ChronosTomlPatch {
    private static final Pattern KEY_LINE =
            Pattern.compile("^(\\s*)([A-Za-z][A-Za-z0-9_]*)\\s*=\\s*.*$");

    private ChronosTomlPatch() {}

    public static void writeSeed(Path chronosToml, String body) throws IOException {
        Files.createDirectories(chronosToml.getParent());
        Files.writeString(chronosToml, body, StandardCharsets.UTF_8);
    }

    public static void apply(Path chronosToml, Map<String, Object> values) throws IOException {
        if (values == null || values.isEmpty()) {
            return;
        }
        Map<String, String> rendered = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : values.entrySet()) {
            rendered.put(e.getKey(), renderValue(e.getValue()));
        }
        if (!Files.isRegularFile(chronosToml)) {
            StringBuilder seed = new StringBuilder();
            for (Map.Entry<String, String> e : rendered.entrySet()) {
                seed.append(e.getKey()).append(" = ").append(e.getValue()).append('\n');
            }
            writeSeed(chronosToml, seed.toString());
            return;
        }
        String original = Files.readString(chronosToml);
        String[] lines = original.split("\n", -1);
        boolean[] replaced = new boolean[rendered.size()];
        int i = 0;
        for (String key : rendered.keySet()) {
            replaced[i++] = false;
        }
        StringBuilder out = new StringBuilder();
        for (String line : lines) {
            Matcher m = KEY_LINE.matcher(line);
            if (m.matches()) {
                String key = m.group(2);
                if (rendered.containsKey(key)) {
                    out.append(m.group(1)).append(key).append(" = ").append(rendered.get(key));
                    markReplaced(replaced, rendered, key);
                } else {
                    out.append(line);
                }
            } else {
                out.append(line);
            }
            out.append('\n');
        }
        for (Map.Entry<String, String> e : rendered.entrySet()) {
            if (!wasReplaced(replaced, rendered, e.getKey())) {
                out.append(e.getKey()).append(" = ").append(e.getValue()).append('\n');
            }
        }
        String patched = out.toString();
        if (patched.endsWith("\n\n")) {
            patched = patched.substring(0, patched.length() - 1);
        }
        Files.writeString(chronosToml, patched, StandardCharsets.UTF_8);
    }

    private static String renderValue(Object value) {
        if (value instanceof Boolean b) {
            return b.toString();
        }
        if (value instanceof Number n) {
            return n.toString();
        }
        String s = String.valueOf(value);
        if (s.startsWith("\"") && s.endsWith("\"")) {
            return s;
        }
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static void markReplaced(boolean[] flags, Map<String, String> keys, String key) {
        int index = 0;
        for (String k : keys.keySet()) {
            if (k.equals(key)) {
                flags[index] = true;
                return;
            }
            index++;
        }
    }

    private static boolean wasReplaced(boolean[] flags, Map<String, String> keys, String key) {
        int index = 0;
        for (String k : keys.keySet()) {
            if (k.equals(key)) {
                return flags[index];
            }
            index++;
        }
        return false;
    }

    public static Map<String, Object> castPatch(Map<String, Object> raw) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : raw.entrySet()) {
            out.put(e.getKey(), e.getValue());
        }
        return out;
    }
}
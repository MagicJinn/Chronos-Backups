package com.magicjinn.chronos.tooling.TestServers.profile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

/** Loads test sets and run profiles from {@code tooling/testservers/}. */
public final class TestServersDefinitions {
    private static final Gson GSON = new Gson();

    private TestServersDefinitions() {}

    public static RunProfile loadProfile(String id) throws IOException {
        Path file = TestServersLayout.PROFILES_DIR.resolve(id + ".json");
        if (!Files.isRegularFile(file)) {
            throw new IOException("Unknown profile: " + id + " (missing " + file + ")");
        }
        Map<String, Object> raw = readObject(file);
        RunProfile profile = new RunProfile();
        profile.id = str(raw.get("id"));
        if (profile.id.isBlank()) {
            profile.id = id;
        }
        profile.title = str(raw.get("title"));
        profile.bootsPerTarget = num(raw.get("bootsPerTarget"), 1);
        profile.onTestSetFailure = str(raw.get("onTestSetFailure"));
        if (profile.onTestSetFailure.isBlank()) {
            profile.onTestSetFailure = "abort";
        }
        profile.longShutdownMarkerGroups = strList(raw.get("longShutdownMarkerGroups"));
        profile.stopServerAfterProfile = bool(raw.get("stopServerAfterProfile"), true);
        profile.testSets = new ArrayList<>();
        for (Object item : list(raw.get("testSets"))) {
            Map<String, Object> entry = castMap(item);
            TestSetRef ref = new TestSetRef();
            ref.id = str(entry.get("id"));
            ref.entry = str(entry.get("entry"));
            if (ref.entry.isBlank()) {
                ref.entry = "warm-continue";
            }
            profile.testSets.add(ref);
        }
        if (profile.testSets.isEmpty()) {
            throw new IOException("Profile " + id + " has no testSets");
        }
        return profile;
    }

    public static TestSet loadTestSet(String id) throws IOException {
        Path file = TestServersLayout.SETS_DIR.resolve(id + ".json");
        if (!Files.isRegularFile(file)) {
            throw new IOException("Unknown test set: " + id + " (missing " + file + ")");
        }
        Map<String, Object> raw = readObject(file);
        TestSet set = new TestSet();
        set.id = str(raw.get("id"));
        if (set.id.isBlank()) {
            set.id = id;
        }
        set.title = str(raw.get("title"));
        set.skipBootstrapWhenWarm = bool(raw.get("skipBootstrapWhenWarm"), false);
        set.bootstrap = Bootstrap.parse(castMapOrNull(raw.get("bootstrap")));
        set.stages = new ArrayList<>();
        for (Object item : list(raw.get("stages"))) {
            set.stages.add(Stage.parse(castMap(item)));
        }
        set.teardown = Teardown.parse(castMapOrNull(raw.get("teardown")));
        return set;
    }

    private static Map<String, Object> readObject(Path file) throws IOException {
        return GSON.fromJson(Files.readString(file), new TypeToken<Map<String, Object>>() {}.getType());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object value) {
        return (Map<String, Object>) Objects.requireNonNull(value);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMapOrNull(Object value) {
        return value == null ? null : (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object value) {
        return value == null ? List.of() : (List<Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<String> strList(Object value) {
        return value == null ? List.of() : (List<String>) value;
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static boolean bool(Object value, boolean fallback) {
        return value instanceof Boolean b ? b : fallback;
    }

    private static int num(Object value, int fallback) {
        if (value instanceof Number n) {
            return n.intValue();
        }
        return fallback;
    }

    public static final class RunProfile {
        public String id;
        public String title;
        public int bootsPerTarget;
        public String onTestSetFailure;
        public List<String> longShutdownMarkerGroups = List.of();
        public boolean stopServerAfterProfile;
        public List<TestSetRef> testSets;
    }

    public static final class TestSetRef {
        public String id;
        /** cold | warm-continue | warm-restart */
        public String entry;
    }

    public static final class TestSet {
        public String id;
        public String title;
        public boolean skipBootstrapWhenWarm;
        public Bootstrap bootstrap;
        public List<Stage> stages;
        public Teardown teardown;
    }

    public static final class Bootstrap {
        public List<String> readyMarkerGroups = List.of();
        public List<String> abortMarkerGroups = List.of();
        public String seedChronosToml;

        static Bootstrap parse(Map<String, Object> raw) {
            if (raw == null) {
                return null;
            }
            Bootstrap b = new Bootstrap();
            b.readyMarkerGroups = strList(raw.get("readyMarkerGroups"));
            b.abortMarkerGroups = strList(raw.get("abortMarkerGroups"));
            b.seedChronosToml = str(raw.get("seedChronosToml"));
            return b;
        }
    }

    public static final class Stage {
        public String id;
        public List<Map<String, Object>> actions = List.of();
        public LogCondition completeWhen;
        public LogCondition successWhen;
        public LogCondition failureWhen;
        public LogCondition warnWhen;
        public long timeoutMs = 600_000L;
        public boolean completeAfterActions;

        static Stage parse(Map<String, Object> raw) {
            Stage s = new Stage();
            s.id = str(raw.get("id"));
            s.actions = new ArrayList<>();
            for (Object item : list(raw.get("actions"))) {
                s.actions.add(castMap(item));
            }
            s.completeWhen = LogCondition.parse(castMapOrNull(raw.get("completeWhen")));
            s.successWhen = LogCondition.parse(castMapOrNull(raw.get("successWhen")));
            s.failureWhen = LogCondition.parse(castMapOrNull(raw.get("failureWhen")));
            s.warnWhen = LogCondition.parse(castMapOrNull(raw.get("warnWhen")));
            if (raw.get("timeoutMs") instanceof Number n) {
                s.timeoutMs = n.longValue();
            }
            s.completeAfterActions = bool(raw.get("completeAfterActions"), false);
            return s;
        }
    }

    public static final class Teardown {
        public boolean stopServer;

        static Teardown parse(Map<String, Object> raw) {
            Teardown t = new Teardown();
            if (raw == null) {
                t.stopServer = false;
                return t;
            }
            t.stopServer = bool(raw.get("stopServer"), false);
            return t;
        }
    }
}
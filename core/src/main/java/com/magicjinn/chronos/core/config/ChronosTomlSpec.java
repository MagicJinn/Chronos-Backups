package com.magicjinn.chronos.core.config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import com.electronwill.nightconfig.core.Config;

/**
 * Single place for {@code chronos.toml} keys, comments, load, and render.
 * Default values stay on {@link ModConfig} fields. To add a setting, add the field
 * on {@link ModConfig}, then one entry in {@link #ENTRIES}.
 */
public final class ChronosTomlSpec {
    public static final String KEY_SHOULD_KEEP_LOCAL_BACKUPS = "shouldKeepLocalBackups";
    public static final String KEY_BACKUP_FOLDER_NAME = "backupFolderName";
    public static final String KEY_PRUNE_CHUNKS = "pruneChunks";
    public static final String KEY_PRUNE_TIME_REQUIREMENT_SECONDS = "pruneTimeRequirementSeconds";
    public static final String KEY_PRUNE_MAX_WORKER_THREADS = "pruneMaxWorkerThreads";
    public static final String KEY_SCHEDULE_BACKUPS = "scheduleBackups";
    public static final String KEY_BACKUP_INTERVAL_SECONDS = "backupIntervalSeconds";
    public static final String KEY_MAX_STORED_BACKUPS = "maxStoredBackups";
    public static final String KEY_COMPRESSION_METHOD = "compressionMethod";
    public static final String KEY_ALLOW_NATIVE_GIT = "allowNativeGit";
    public static final String KEY_COPY_BLACKLIST = "copyBlacklist";
    public static final String KEY_GOOGLE_DRIVE_ENABLED = "googleDriveEnabled";
    public static final String KEY_COMMAND_REQUIRED_PERMISSION_LEVEL = "commandRequiredPermissionLevel";
    public static final String KEY_CHAT_PREFIX = "chatPrefix";
    public static final String KEY_AUTO_RELOAD = "autoReload";
    public static final String KEY_CONFIG_VERSION = "configVersion";

    /** Internal config format version. Bump when the on-disk layout changes. */
    public static final int CONFIG_VERSION = 4;

    /** Settings that require a full restart to take effect (currently none) */
    private static final List<String> RESTART_REQUIRED_KEYS = Collections.emptyList();

    /**
     * Stable order = on-disk order. Add new user settings here (and the field on
     * {@link ModConfig}).
     */
    private static final List<Entry> ENTRIES = Collections.unmodifiableList(Arrays.asList(
            string(KEY_BACKUP_FOLDER_NAME,
                    (c, v) -> c.backupFolderName = v,
                    c -> c.backupFolderName,
                    "# Single folder name under the Minecraft run directory for backups.",
                    "# Must not contain path separators or \"..\". Invalid values fall back to \"backups\".",
                    "# Example: \"backups\""),
            bool(KEY_PRUNE_CHUNKS,
                    (c, v) -> c.pruneChunks = v,
                    c -> c.pruneChunks,
                    "# Whether chunk pruning is enabled for backup snapshots.",
                    "# If false, Chronos copies the world snapshot without pruning any chunk data."),
            integer(KEY_PRUNE_TIME_REQUIREMENT_SECONDS,
                    (c, v) -> c.pruneTimeRequirementSeconds = v,
                    c -> c.pruneTimeRequirementSeconds,
                    "# Minimum playtime (in seconds) for a region to count toward snapshot pruning.",
                    "# The lower the value, the more chunks are kept in the backup."),
            integer(KEY_PRUNE_MAX_WORKER_THREADS,
                    (c, v) -> c.pruneMaxWorkerThreads = v,
                    c -> c.pruneMaxWorkerThreads,
                    "# Max worker threads used by native pruning.",
                    "# 0 uses auto thread selection, positive values set the maximum parallelism."),
            bool(KEY_SCHEDULE_BACKUPS,
                    (c, v) -> c.scheduleBackups = v,
                    c -> c.scheduleBackups,
                    "# Whether to run backups on a timer. If false, only manual /chronos backups run."),
            integer(KEY_BACKUP_INTERVAL_SECONDS,
                    (c, v) -> c.backupIntervalSeconds = v,
                    c -> c.backupIntervalSeconds,
                    "# Seconds between automatic backup runs (whole numbers only).",
                    "# Example: 1800 = every 30 minutes, 3600 = hourly."),
            maxStoredBackups(
                    "# Maximum backups kept per world.",
                    "# One number applies to both local disk and remote (cloud) retention.",
                    "# Two numbers separated by a comma set them separately: local, remote",
                    "# (example: \"5, 10\" keeps 5 locally and 10 on the remote).",
                    "# After a successful backup, oldest local and remote Chronos backups are trimmed to their caps.",
                    "# Not enforced when compressionMethod = \"git\".",
                    "# Recommended value: 5. Values lower than 3 save space but risk losing older restore points.",
                    "# Values below 1 disable automatic removal for that side."),
            compressionMethod(
                    "# Snapshot storage: \"zip\", \"7z\" (or \"7zip\"), \"none\", or \"git\".",
                    "# \"zip\": writes a compressed .zip per backup.",
                    "# \"7z\": writes a compressed .7z per backup (LZMA2).",
                    "# \"none\": stores an uncompressed folder per backup.",
                    "# \"git\": instead of multiple loose backups, keeps an incremental Git repo for Git based backups,",
                    "# which can be managed by git (cli) and Git-clients like Github Desktop.",
                    "# Unchanged files are skipped for speed and space-efficiency.",
                    "# maxStoredBackups is not applied in git mode."),
            bool(KEY_ALLOW_NATIVE_GIT,
                    (c, v) -> c.allowNativeGit = v,
                    c -> c.allowNativeGit,
                    "# When true, git-mode prefers native git on PATH if available.",
                    "# When false, git-mode always uses bundled gitoxide."),
            bool(KEY_GOOGLE_DRIVE_ENABLED,
                    (c, v) -> c.googleDriveEnabled = v,
                    c -> c.googleDriveEnabled,
                    "# Whether backups should be uploaded to Google Drive.",
                    "# Requires OAuth credentials to be set up. After enabling, check the console for instructions."),
            bool(KEY_SHOULD_KEEP_LOCAL_BACKUPS,
                    (c, v) -> c.shouldKeepLocalBackups = v,
                    c -> c.shouldKeepLocalBackups,
                    "# When true, keep local backups after a successful cloud upload.",
                    "# When false, each backup is deleted locally once it has been uploaded."),
            stringList(KEY_COPY_BLACKLIST,
                    (c, v) -> c.copyBlacklist = v,
                    c -> c.copyBlacklist,
                    "# Paths to exclude from the backup snapshot copy (names anywhere under the world, or relative paths",
                    "# with /)."),
            integer(KEY_COMMAND_REQUIRED_PERMISSION_LEVEL,
                    (c, v) -> c.commandRequiredPermissionLevel = v,
                    c -> c.commandRequiredPermissionLevel,
                    "# Minimum permission level (0-4) required to run /chronos.",
                    "# 4 matches highly sensitive vanilla commands (e.g. /stop), 0 allows any command source that can run commands."),
            string(KEY_CHAT_PREFIX,
                    (c, v) -> c.chatPrefix = v,
                    c -> c.chatPrefix,
                    "# Label shown inside [brackets] on Chronos server chat messages on Minecraft 1.13+ (/tellraw).",
                    "# Has no effect on 1.12 and below, which use /say (vanilla already labels those as server).",
                    "# Example: \"Chronos\" renders as \"[Chronos] \""),
            bool(KEY_AUTO_RELOAD,
                    (c, v) -> c.autoReload = v,
                    c -> c.autoReload,
                    "# When true, Chronos polls this file about every second and reloads it automatically.",
                    "# /chronos reload always forces a reload regardless of this setting.")));

    public static ModConfig load(Config cfg, ModConfig defaults) {
        ModConfig out = new ModConfig();
        for (Entry entry : ENTRIES) {
            entry.load(cfg, out, defaults);
        }
        return out;
    }

    /**
     * Human-readable lines for values that differ between two configs (for reload
     * logs).
     */
    public static List<String> describeChanges(ModConfig before, ModConfig after) {
        List<String> changes = new ArrayList<String>();
        if (before == null || after == null)
            return changes;

        for (Entry entry : ENTRIES) {
            String line = entry.describeChange(before, after);
            if (line != null)
                changes.add(line);
        }
        return changes;
    }

    /**
     * Logs settings that changed but cannot take effect until Minecraft is
     * restarted. (Currently none.)
     */
    public static void logRestartRequiredChanges(ModConfig before, ModConfig after) {
        if (before == null || after == null || RESTART_REQUIRED_KEYS.isEmpty())
            return;

        for (Entry entry : ENTRIES) {
            if (!RESTART_REQUIRED_KEYS.contains(entry.key()))
                continue;

            String line = entry.describeChange(before, after);
            if (line != null)
                com.magicjinn.chronos.core.ChronosLogger.warn(
                        "Config change requires a restart to fully apply: " + line);
        }
    }

    /**
     * Full file body: stable key order, comments tuned for reading in a text
     * editor. The format version key is last so the on-disk layout stays easy to
     * read from top to bottom.
     */
    public static String renderDocument(ModConfig config) {
        List<String> lines = new ArrayList<String>();
        lines.add("# Chronos Backup");
        lines.add("#");
        lines.add(
                "# Chronos reloads this file automatically a few seconds after you save it (when autoReload is true).");
        lines.add("# /chronos reload forces an immediate reload. A full restart is not required for these settings.");
        lines.add("#");
        for (Entry entry : ENTRIES) {
            entry.render(lines, config);
            lines.add("");
        }
        lines.add("# Internal: Config format version (updated automatically when the layout changes).");
        lines.add(KEY_CONFIG_VERSION + " = " + CONFIG_VERSION);
        lines.add("");
        return String.join("\n", lines);
    }

    private static Entry string(final String key, final StringSet set, final StringGet get,
            final String... comments) {
        return new Entry() {
            @Override
            public void load(Config cfg, ModConfig out, ModConfig defaults) {
                set.set(out, cfg.getOrElse(key, get.get(defaults)));
            }

            @Override
            public void render(List<String> lines, ModConfig config) {
                addComments(lines, comments);
                lines.add(key + " = " + tomlStringLiteral(get.get(config)));
            }

            @Override
            public String key() {
                return key;
            }

            @Override
            public String describeChange(ModConfig before, ModConfig after) {
                return changeLine(key, get.get(before), get.get(after), ChronosTomlSpec::formatQuoted);
            }
        };
    }

    private static Entry bool(final String key, final BoolSet set, final BoolGet get,
            final String... comments) {
        return new Entry() {
            @Override
            public void load(Config cfg, ModConfig out, ModConfig defaults) {
                set.set(out, cfg.getOrElse(key, get.get(defaults)));
            }

            @Override
            public void render(List<String> lines, ModConfig config) {
                addComments(lines, comments);
                lines.add(key + " = " + get.get(config));
            }

            @Override
            public String key() {
                return key;
            }

            @Override
            public String describeChange(ModConfig before, ModConfig after) {
                return changeLine(key, get.get(before), get.get(after));
            }
        };
    }

    private static Entry integer(final String key, final IntSet set, final IntGet get,
            final String... comments) {
        return new Entry() {
            @Override
            public void load(Config cfg, ModConfig out, ModConfig defaults) {
                set.set(out, cfg.getIntOrElse(key, get.get(defaults)));
            }

            @Override
            public void render(List<String> lines, ModConfig config) {
                addComments(lines, comments);
                lines.add(key + " = " + get.get(config));
            }

            @Override
            public String key() {
                return key;
            }

            @Override
            public String describeChange(ModConfig before, ModConfig after) {
                return changeLine(key, get.get(before), get.get(after));
            }
        };
    }

    /**
     * {@code maxStoredBackups}: one number sets local and remote,
     * {@code "local, remote"}
     * (or a 2-element array) sets them separately.
     */
    private static Entry maxStoredBackups(final String... comments) {
        return new Entry() {
            @Override
            public void load(Config cfg, ModConfig out, ModConfig defaults) {
                Object raw = cfg.get(KEY_MAX_STORED_BACKUPS);
                int[] parsed = parseMaxStoredBackups(raw);
                if (parsed == null) {
                    out.maxStoredBackups = defaults.maxStoredBackups;
                    out.maxStoredBackupsRemote = defaults.maxStoredBackupsRemote;
                    return;
                }
                out.maxStoredBackups = parsed[0];
                out.maxStoredBackupsRemote = parsed[1];
            }

            @Override
            public void render(List<String> lines, ModConfig config) {
                addComments(lines, comments);
                lines.add(KEY_MAX_STORED_BACKUPS + " = " + formatMaxStoredBackups(
                        config.maxStoredBackups, config.maxStoredBackupsRemote));
            }

            @Override
            public String key() {
                return KEY_MAX_STORED_BACKUPS;
            }

            @Override
            public String describeChange(ModConfig before, ModConfig after) {
                String oldVal = formatMaxStoredBackupsDisplay(
                        before.maxStoredBackups, before.maxStoredBackupsRemote);
                String newVal = formatMaxStoredBackupsDisplay(
                        after.maxStoredBackups, after.maxStoredBackupsRemote);
                return changeLine(KEY_MAX_STORED_BACKUPS, oldVal, newVal);
            }
        };
    }

    /** {@code null} when {@code raw} is missing or invalid. */
    static int[] parseMaxStoredBackups(Object raw) {
        if (raw == null)
            return null;

        if (raw instanceof Number) {
            int both = ((Number) raw).intValue();
            return new int[] { both, both };
        }

        if (raw instanceof List) {
            List<?> list = (List<?>) raw;
            if (list.isEmpty() || list.size() > 2)
                return null;

            Integer first = parseMaxStoredPart(list.get(0));
            if (first == null)
                return null;

            // If only one number, apply to both local and remote
            if (list.size() == 1)
                return new int[] { first, first };

            Integer second = parseMaxStoredPart(list.get(1));
            if (second == null)
                return null;

            return new int[] { first, second };
        }
        String text = raw.toString().trim();
        if (text.isEmpty())
            return null;

        String[] parts = text.split(",", -1);
        if (parts.length == 1) {
            Integer both = parseMaxStoredPart(parts[0]);
            if (both == null)
                return null;

            // If only one "number", apply to both local and remote
            return new int[] { both, both };
        }
        if (parts.length == 2) {
            Integer local = parseMaxStoredPart(parts[0]);
            Integer remote = parseMaxStoredPart(parts[1]);
            if (local == null || remote == null)
                return null;

            return new int[] { local, remote };
        }
        return null;
    }

    private static Integer parseMaxStoredPart(Object part) {
        if (part == null)
            return null;

        if (part instanceof Number)
            return ((Number) part).intValue();

        String text = part.toString().trim();
        if (text.isEmpty())
            return null;

        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String formatMaxStoredBackups(int local, int remote) {
        String display = formatMaxStoredBackupsDisplay(local, remote);
        if (local == remote)
            return display;

        return tomlStringLiteral(display);
    }

    private static String formatMaxStoredBackupsDisplay(int local, int remote) {
        if (local == remote)
            return Integer.toString(local);

        return local + ", " + remote;
    }

    private static Entry compressionMethod(final String... comments) {
        return new Entry() {
            @Override
            public void load(Config cfg, ModConfig out, ModConfig defaults) {
                out.compressionMethod = CompressionMethod.fromTomlValue(
                        cfg.get(KEY_COMPRESSION_METHOD),
                        defaults.compressionMethod);
            }

            @Override
            public void render(List<String> lines, ModConfig config) {
                addComments(lines, comments);
                lines.add(KEY_COMPRESSION_METHOD + " = "
                        + tomlStringLiteral(config.compressionMethod.toTomlValue()));
            }

            @Override
            public String key() {
                return KEY_COMPRESSION_METHOD;
            }

            @Override
            public String describeChange(ModConfig before, ModConfig after) {
                return changeLine(KEY_COMPRESSION_METHOD, before.compressionMethod, after.compressionMethod);
            }
        };
    }

    private static Entry stringList(final String key, final ListSet set, final ListGet get,
            final String... comments) {
        return new Entry() {
            @Override
            public void load(Config cfg, ModConfig out, ModConfig defaults) {
                Object raw = cfg.get(key);
                if (!(raw instanceof List)) {
                    set.set(out, new ArrayList<String>(get.get(defaults)));
                    return;
                }
                List<?> fromFile = (List<?>) raw;
                List<String> parsed = new ArrayList<String>();
                for (Object o : fromFile) {
                    if (o == null) {
                        continue;
                    }
                    String s = o.toString().trim();
                    if (!s.isEmpty()) {
                        parsed.add(s);
                    }
                }
                set.set(out, parsed);
            }

            @Override
            public void render(List<String> lines, ModConfig config) {
                addComments(lines, comments);
                lines.add(key + " = [");
                List<String> list = get.get(config);
                if (list != null) {
                    for (int i = 0; i < list.size(); i++) {
                        String row = "  " + tomlStringLiteral(list.get(i));
                        if (i + 1 < list.size()) {
                            row += ",";
                        }
                        lines.add(row);
                    }
                }
                lines.add("]");
            }

            @Override
            public String key() {
                return key;
            }

            @Override
            public String describeChange(ModConfig before, ModConfig after) {
                return changeLine(key, get.get(before), get.get(after));
            }
        };
    }

    private static void addComments(List<String> lines, String[] comments) {
        for (String comment : comments) {
            lines.add(comment);
        }
    }

    /** {@code null} when unchanged. */
    private static String changeLine(String key, Object oldVal, Object newVal) {
        return changeLine(key, oldVal, newVal, String::valueOf);
    }

    private static String changeLine(String key, Object oldVal, Object newVal,
            Function<Object, String> format) {
        if (Objects.equals(oldVal, newVal))
            return null;

        return key + ": " + format.apply(oldVal) + " -> " + format.apply(newVal);
    }

    private interface Entry {
        void load(Config cfg, ModConfig out, ModConfig defaults);

        void render(List<String> lines, ModConfig config);

        String key();

        /** {@code null} when unchanged. */
        String describeChange(ModConfig before, ModConfig after);
    }

    private static String formatQuoted(Object s) {
        return tomlStringLiteral(s == null ? "" : s.toString());
    }

    private interface StringGet {
        String get(ModConfig c);
    }

    private interface StringSet {
        void set(ModConfig c, String v);
    }

    private interface BoolGet {
        boolean get(ModConfig c);
    }

    private interface BoolSet {
        void set(ModConfig c, boolean v);
    }

    private interface IntGet {
        int get(ModConfig c);
    }

    private interface IntSet {
        void set(ModConfig c, int v);
    }

    private interface ListGet {
        List<String> get(ModConfig c);
    }

    private interface ListSet {
        void set(ModConfig c, List<String> v);
    }

    private static String tomlStringLiteral(String s) {
        if (s == null) {
            return "\"\"";
        }
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private ChronosTomlSpec() {
    }
}

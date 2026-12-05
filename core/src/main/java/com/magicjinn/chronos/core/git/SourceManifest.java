package com.magicjinn.chronos.core.git;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

/**
 * We cannot do a git-diff of the post-prune files, because this would require
 * pruning files before diff, which wastes compute. Therefor, we store a
 * manifest of the previously live source files in a special directory. We
 * compare it to the current live source files to get the list of files that
 * were changed. If changed, re-prune the files.
 */
public final class SourceManifest {
    public static final int SCHEMA_VERSION = 1; // Increment when the on-disk layout changes.
    public static final String CHRONOS_DIR = ".chronos";
    public static final String MANIFEST_FILE_NAME = "source-manifest.json";
    public static final String META_FILE_NAME = "backup-meta.json";

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public int version = SCHEMA_VERSION;

    /**
     * SHA-256 of {@code chronos.toml} from the last successful git snapshot.
     * Any file change invalidates incremental hashing ({@code forceAll}).
     * Field name kept for on-disk JSON compatibility.
     */
    public String prunePolicyHash = "";

    public Map<String, FileEntry> files = new LinkedHashMap<String, FileEntry>();

    public static final class FileEntry {
        public String hash = "";
        public long size;

        public FileEntry(String hash, long size) {
            this.hash = hash;
            this.size = size;
        }
    }

    public static Path chronosDir(Path worktree) {
        return worktree.resolve(CHRONOS_DIR);
    }

    public static Path manifestPath(Path worktree) {
        return chronosDir(worktree).resolve(MANIFEST_FILE_NAME);
    }

    public static Path metaPath(Path worktree) {
        return chronosDir(worktree).resolve(META_FILE_NAME);
    }

    public static SourceManifest empty(String prunePolicyHash) {
        SourceManifest m = new SourceManifest();
        m.prunePolicyHash = prunePolicyHash == null ? "" : prunePolicyHash;
        return m;
    }

    public static SourceManifest load(Path path) throws IOException {
        if (path == null || !Files.isRegularFile(path))
            return empty("");

        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            SourceManifest loaded = GSON.fromJson(reader, SourceManifest.class);
            if (loaded == null)
                return empty("");

            if (loaded.files == null)
                loaded.files = new LinkedHashMap<String, FileEntry>();

            if (loaded.prunePolicyHash == null)
                loaded.prunePolicyHash = "";

            if (loaded.version <= 0)
                loaded.version = SCHEMA_VERSION;

            return loaded;
        } catch (JsonParseException e) {
            throw new IOException("Invalid Chronos source manifest at " + path + ": " + e.getMessage(), e);
        }
    }

    public void save(Path path) throws IOException {
        Path parent = path.getParent();
        if (parent != null)
            Files.createDirectories(parent);

        if (files == null)
            files = new LinkedHashMap<String, FileEntry>();

        version = SCHEMA_VERSION;
        try (Writer writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
            GSON.toJson(this, writer);
        }
    }

    /**
     * SHA-256 of {@code chronos.toml} bytes. Empty string if the file is missing.
     */
    public static String hashConfigFile(Path configFile) {
        try {
            if (configFile == null || !Files.isRegularFile(configFile))
                return "";
            return sha256Hex(Files.readAllBytes(configFile));
        } catch (IOException e) {
            return "";
        }
    }

    public boolean policyMatches(String expectedPolicyHash) {
        return Objects.equals(
                prunePolicyHash == null ? "" : prunePolicyHash,
                expectedPolicyHash == null ? "" : expectedPolicyHash);
    }

    private static String sha256Hex(byte[] input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] dig = md.digest(input);
            StringBuilder hex = new StringBuilder(dig.length * 2);
            for (byte b : dig) {
                hex.append(String.format(Locale.ROOT, "%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            return "";
        }
    }
}

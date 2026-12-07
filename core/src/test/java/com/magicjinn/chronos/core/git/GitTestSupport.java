package com.magicjinn.chronos.core.git;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import com.magicjinn.chronos.core.BackupRuntimeContext;
import com.magicjinn.chronos.core.RustPrunerBridge;
import com.magicjinn.chronos.core.ServerEnvironment;
import com.magicjinn.chronos.core.config.GitBackupTestConfig;
import com.magicjinn.chronos.core.config.ModConfig;

/** Shared fixtures for git backup tests. */
final class GitTestSupport {
    private GitTestSupport() {}

    static ModConfig installGitTestConfig(boolean allowNativeGit) {
        return GitBackupTestConfig.installGitMode(allowNativeGit);
    }

    static void restoreConfig(ModConfig previous) {
        GitBackupTestConfig.restore(previous);
    }

    static void writeUtf8(Path path, String text) throws IOException {
        Path parent = path.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.write(path, text.getBytes(StandardCharsets.UTF_8));
    }

    static void ensureRustPrunerLoaded() throws IOException {
        Path probeRoot = Files.createTempDirectory("chronos-rust-probe");
        Path result = Files.createTempFile("chronos-rust-probe", ".json");
        try {
            Files.createDirectories(probeRoot);
            RustPrunerBridge.scanWorldSources(
                    probeRoot,
                    Collections.emptyList(),
                    "{}",
                    "",
                    true,
                    result,
                    1);
        } finally {
            Files.deleteIfExists(result);
        }
    }

    static BackupRuntimeContext testContext(Path runDir, Path worldRoot, String worldName) {
        ServerEnvironment env =
                new ServerEnvironment() {
                    @Override
                    public boolean isDedicatedServer() {
                        return true;
                    }

                    @Override
                    public String getWorldName() {
                        return worldName;
                    }

                    @Override
                    public Path getRunDirectory() {
                        return runDir;
                    }

                    @Override
                    public Path getWorldSaveRoot() {
                        return worldRoot;
                    }
                };
        return new BackupRuntimeContext(
                env,
                null,
                null,
                ignored -> {},
                ignored -> {},
                ignored -> {});
    }

    static void populateFakeWorld(Path worldRoot) throws IOException {
        Files.createDirectories(worldRoot.resolve("region"));
        Files.createDirectories(worldRoot.resolve("data/nested"));
        writeBytes(worldRoot.resolve("level.dat"), mcaLikeHeader());
        writeBytes(worldRoot.resolve("region/r.0.0.mca"), mcaLikeHeader());
        writeBytes(worldRoot.resolve("region/r.0.1.mca"), mcaLikeHeader());
        writeUtf8(worldRoot.resolve("data/nested/readme.txt"), "chronos-git-test");
    }

    static void writeBytes(Path target, byte[] bytes) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.write(target, bytes);
    }

    static byte[] mcaLikeHeader() {
        byte[] buf = new byte[8192];
        for (int i = 0; i < buf.length; i++) {
            buf[i] = (byte) (i & 0xff);
        }
        buf[0] = 0x1f;
        buf[1] = (byte) 0x8b;
        return buf;
    }

    static byte[] randomBytes(int length) throws IOException {
        byte[] buf = new byte[length];
        java.nio.file.Path urandom = java.nio.file.Paths.get("/dev/urandom");
        try (InputStream random = Files.newInputStream(urandom)) {
            int read = 0;
            while (read < length) {
                int n = random.read(buf, read, length - read);
                if (n < 0) {
                    break;
                }
                read += n;
            }
        } catch (IOException e) {
            for (int i = 0; i < length; i++) {
                buf[i] = (byte) (Math.abs(new java.util.Random(i).nextInt()) & 0xff);
            }
        }
        return buf;
    }

    static Map<String, String> hashFileTree(Path root) throws IOException {
        Map<String, String> out = new TreeMap<String, String>();
        if (!Files.exists(root)) {
            return out;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile)
                    .forEach(
                            path -> {
                                String rel =
                                        root.relativize(path)
                                                .toString()
                                                .replace('\\', '/');
                                if (rel.startsWith(".git/") || rel.equals(".git")) {
                                    return;
                                }
                                try {
                                    out.put(rel, sha256Hex(Files.readAllBytes(path)));
                                } catch (IOException e) {
                                    throw new RuntimeException(e);
                                }
                            });
        }
        return out;
    }

    static void assertTreesMatch(Map<String, String> expected, Map<String, String> actual) {
        if (!expected.equals(actual)) {
            List<String> lines = new ArrayList<String>();
            for (String key : new TreeMap<String, String>(expected).keySet()) {
                if (!actual.containsKey(key)) {
                    lines.add("missing in restore: " + key);
                } else if (!expected.get(key).equals(actual.get(key))) {
                    lines.add("hash mismatch at " + key);
                }
            }
            for (String key : actual.keySet()) {
                if (!expected.containsKey(key)) {
                    lines.add("unexpected file in restore: " + key);
                }
            }
            throw new AssertionError(
                    "Restore tree mismatch:\n" + String.join("\n", lines));
        }
    }

    /** @return whether a new commit/tag was created */
    static boolean runIncrementalBackup(
            Path worldRoot, Path worktree, String backupId, String worldName)
            throws IOException {
        return runIncrementalBackup(
                worldRoot,
                Collections.singletonList(worldRoot),
                worktree,
                backupId,
                worldName);
    }

    /**
     * Multi-container layout (Bukkit/Paper sibling worlds under the run directory).
     */
    static boolean runIncrementalBackup(
            Path layoutRoot,
            List<Path> saveContainers,
            Path worktree,
            String backupId,
            String worldName)
            throws IOException {
        Path runDir = layoutRoot.getParent() != null ? layoutRoot.getParent() : layoutRoot;
        // When layoutRoot is the server run dir itself, use it as runDirectory.
        if (saveContainers.size() > 1) {
            runDir = layoutRoot;
        }
        Path primary = saveContainers.isEmpty() ? layoutRoot : saveContainers.get(0);
        BackupRuntimeContext ctx = testContext(runDir, primary, worldName);
        return GitBackupEngine.runIncrementalBackup(
                ctx, layoutRoot, saveContainers, worktree, backupId);
    }

    static long gitDirSizeBytes(Path worktree) throws IOException {
        Path gitDir = worktree.resolve(".git");
        if (!Files.exists(gitDir)) {
            return 0L;
        }
        long total = 0L;
        try (Stream<Path> walk = Files.walk(gitDir)) {
            total =
                    walk.filter(Files::isRegularFile)
                            .mapToLong(
                                    p -> {
                                        try {
                                            return Files.size(p);
                                        } catch (IOException e) {
                                            return 0L;
                                        }
                                    })
                            .sum();
        }
        return total;
    }

    /** Best-effort real git CLI checks (skipped when git is not on PATH). */
    static final class GitCli {
        private static volatile Boolean onPath;

        static boolean isAvailable() {
            Boolean cached = onPath;
            if (cached != null) {
                return cached.booleanValue();
            }
            try {
                Process p = new ProcessBuilder("git", "--version").start();
                boolean finished = p.waitFor(5, TimeUnit.SECONDS);
                onPath = Boolean.valueOf(finished && p.exitValue() == 0);
            } catch (Exception e) {
                onPath = Boolean.FALSE;
            }
            return onPath.booleanValue();
        }

        static String run(Path repo, String... args) throws IOException, InterruptedException {
            List<String> cmd = new ArrayList<String>();
            cmd.add("git");
            cmd.add("-C");
            cmd.add(repo.toAbsolutePath().normalize().toString());
            Collections.addAll(cmd, args);
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            StringBuilder out = new StringBuilder();
            try (BufferedReader reader =
                    new BufferedReader(
                            new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (out.length() > 0) {
                        out.append('\n');
                    }
                    out.append(line);
                }
            }
            boolean finished = p.waitFor(2, TimeUnit.MINUTES);
            if (!finished) {
                p.destroyForcibly();
                throw new IOException("git command timed out: " + cmd);
            }
            if (p.exitValue() != 0) {
                throw new IOException(
                        "git failed (" + p.exitValue() + "): " + out + " cmd=" + cmd);
            }
            return out.toString().trim();
        }

        static int commitCount(Path repo) throws IOException, InterruptedException {
            String out = run(repo, "rev-list", "--count", "HEAD");
            return Integer.parseInt(out.trim());
        }

        static Map<String, String> diffNameStatus(Path repo, String revRange)
                throws IOException, InterruptedException {
            String out = run(repo, "diff", "--name-status", revRange);
            Map<String, String> map = new LinkedHashMap<String, String>();
            if (out.isEmpty()) {
                return map;
            }
            for (String line : out.split("\n")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                String[] parts = trimmed.split("\\s+");
                if (parts.length >= 2) {
                    String status = parts[0];
                    String path = parts[parts.length - 1];
                    map.put(path.replace('\\', '/'), status);
                }
            }
            return map;
        }

        static void assertFsckClean(Path repo) throws IOException, InterruptedException {
            run(repo, "fsck", "--full");
        }

        static void assertCleanWorkingTree(Path repo) throws IOException, InterruptedException {
            String status = run(repo, "status", "--porcelain");
            if (!status.isEmpty()) {
                throw new AssertionError("Expected clean working tree, got:\n" + status);
            }
        }
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] dig = md.digest(bytes);
            StringBuilder hex = new StringBuilder(dig.length * 2);
            for (byte b : dig) {
                hex.append(String.format(Locale.ROOT, "%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
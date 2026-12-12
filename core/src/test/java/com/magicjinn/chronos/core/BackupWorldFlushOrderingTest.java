package com.magicjinn.chronos.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;

import com.magicjinn.chronos.core.config.CompressionMethod;
import com.magicjinn.chronos.core.config.GitBackupTestConfig;
import com.magicjinn.chronos.core.config.ModConfig;

/**
 * Regression for async chunk IO races: backup must not copy until
 * {@link BackupWorldController#prepareWorldFlush} reports durable bytes on disk.
 */
class BackupWorldFlushOrderingTest {
    @TempDir(cleanup = CleanupMode.NEVER)
    Path tempDir;

    private Path previousRunningDirectory;
    private ModConfig previousModConfig;

    @BeforeAll
    static void loadRustPruner() throws Exception {
        Path probeRoot = Files.createTempDirectory("chronos-flush-probe");
        Path result = Files.createTempFile("chronos-flush-probe", ".json");
        try {
            Files.createDirectories(probeRoot);
            RustPrunerBridge.scanWorldSources(
                    probeRoot,
                    java.util.Collections.emptyList(),
                    "{}",
                    "",
                    true,
                    result,
                    1);
        } finally {
            Files.deleteIfExists(result);
            deleteTreeQuietly(probeRoot);
        }
    }

    @BeforeEach
    void setUp() {
        previousRunningDirectory = Core.RunningDirectory;
        previousModConfig = GitBackupTestConfig.peek();
        Backupper.clearShutdownRequest();
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        Backupper.ShutdownBackupper();
        Backupper.clearShutdownRequest();
        Core.RunningDirectory = previousRunningDirectory;
        GitBackupTestConfig.restore(previousModConfig);
        deleteTreeQuietly(tempDir);
    }

    @Test
    void tryBeginBackupWaitsWhilePrepareWorldFlushReturnsFalse() throws Exception {
        Path runDir = tempDir.resolve("server");
        Path world = runDir.resolve("world");
        Files.createDirectories(world.resolve("region"));
        Files.write(world.resolve("level.dat"), new byte[] {1});
        Files.write(world.resolve("region/r.0.0.mca"), new byte[] {0});

        AtomicInteger flushCalls = new AtomicInteger();
        BackupWorldController controller = new BackupWorldController() {
            @Override
            public void saveAllWorldData(Object serverHandle) {}

            @Override
            public boolean setWorldSavingDisabled(Object serverHandle, boolean disabled) {
                return true;
            }

            @Override
            public boolean prepareWorldFlush(Object serverHandle) {
                flushCalls.incrementAndGet();
                return false;
            }
        };

        installNoneCompressionConfig(runDir);
        BackupRuntimeContext context = context(runDir, world, controller);

        assertFalse(Backupper.tryBeginBackup(context));
        assertTrue(Backupper.hasPendingBackupBegin());
        assertFalse(Backupper.isBackupRunActive());
        assertEquals(1, flushCalls.get());

        assertFalse(Backupper.tryBeginBackup(context));
        assertTrue(Backupper.hasPendingBackupBegin());
        assertFalse(Backupper.isBackupRunActive());
        assertEquals(2, flushCalls.get());
    }

    @Test
    void backupContainsBytesWrittenOnlyWhenFlushCompletes() throws Exception {
        Path runDir = tempDir.resolve("server");
        Path world = runDir.resolve("world");
        Path marker = world.resolve("flush-marker.txt");
        Files.createDirectories(world.resolve("region"));
        Files.write(world.resolve("level.dat"), new byte[] {1});
        Files.write(world.resolve("region/r.0.0.mca"), new byte[] {0});
        Files.write(marker, "stale".getBytes(StandardCharsets.UTF_8));

        AtomicInteger flushCalls = new AtomicInteger();
        BackupWorldController controller = new BackupWorldController() {
            @Override
            public void saveAllWorldData(Object serverHandle) {
                // Mimic Forge saveAllChunks: work is "queued", disk still stale.
            }

            @Override
            public boolean setWorldSavingDisabled(Object serverHandle, boolean disabled) {
                return true;
            }

            @Override
            public boolean prepareWorldFlush(Object serverHandle) {
                saveAllWorldData(serverHandle);
                if (flushCalls.incrementAndGet() == 1) {
                    // First tick: queue only. Returning true here would copy "stale".
                    return false;
                }
                try {
                    Files.write(marker, "fresh".getBytes(StandardCharsets.UTF_8));
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
                return true;
            }
        };

        installNoneCompressionConfig(runDir);
        BackupRuntimeContext context = context(runDir, world, controller);

        assertFalse(Backupper.tryBeginBackup(context));
        assertTrue(Backupper.hasPendingBackupBegin());
        assertEquals("stale", readUtf8(marker));

        assertTrue(Backupper.tryBeginBackup(context));
        assertFalse(Backupper.hasPendingBackupBegin());
        assertTrue(Backupper.isBackupRunActive());
        assertEquals("fresh", readUtf8(marker));

        long deadline = System.nanoTime() + 60_000_000_000L;
        while (Backupper.isBackupRunActive() && System.nanoTime() < deadline) {
            Backupper.tickBackupTracker();
            Thread.sleep(20L);
        }
        assertFalse(Backupper.isBackupRunActive(), "backup worker did not finish in time");

        Path backups = runDir.resolve(ChronosBackupArtifacts.DEFAULT_BACKUP_FOLDER_NAME).resolve("world");
        assertTrue(Files.isDirectory(backups), "missing backup dir: " + backups);
        Path copiedMarker = findCopiedMarker(backups);
        assertEquals("fresh", readUtf8(copiedMarker));
    }

    private void installNoneCompressionConfig(Path runDir) {
        Core.RunningDirectory = runDir;
        ModConfig cfg = new ModConfig();
        cfg.compressionMethod = CompressionMethod.NONE;
        cfg.pruneChunks = false;
        cfg.googleDriveEnabled = false;
        cfg.maxStoredBackups = 5;
        GitBackupTestConfig.restore(cfg);
        Backupper.InitializeBackupper();
    }

    private static BackupRuntimeContext context(
            Path runDir, Path world, BackupWorldController controller) {
        ServerEnvironment environment = new ServerEnvironment() {
            @Override
            public boolean isDedicatedServer() {
                return true;
            }

            @Override
            public String getWorldName() {
                return "world";
            }

            @Override
            public Path getRunDirectory() {
                return runDir.toAbsolutePath().normalize();
            }

            @Override
            public Path getWorldSaveRoot() {
                return world.toAbsolutePath().normalize();
            }
        };
        return new BackupRuntimeContext(environment, "server", controller, null, null, null);
    }

    private static Path findCopiedMarker(Path backupsRoot) throws IOException {
        try (Stream<Path> walk = Files.walk(backupsRoot)) {
            return walk
                    .filter(p -> p.getFileName().toString().equals("flush-marker.txt"))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("flush-marker.txt missing under " + backupsRoot));
        }
    }

    private static String readUtf8(Path path) throws IOException {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    private static void deleteTreeQuietly(Path root) throws InterruptedException {
        if (root == null || !Files.exists(root)) {
            return;
        }
        for (int attempt = 0; attempt < 8; attempt++) {
            try (Stream<Path> walk = Files.walk(root)) {
                walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException ignored) {
                    }
                });
            } catch (IOException ignored) {
            }
            if (!Files.exists(root)) {
                return;
            }
            Thread.sleep(30L * (attempt + 1));
        }
    }
}

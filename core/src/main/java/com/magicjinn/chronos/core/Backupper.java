package com.magicjinn.chronos.core;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.URI;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import com.magicjinn.chronos.core.config.CompressionMethod;
import com.magicjinn.chronos.core.config.Config;
import com.magicjinn.chronos.core.config.ModConfig;
import com.magicjinn.chronos.core.git.GitBackupEngine;
import com.magicjinn.chronos.core.git.GitBackupRepository;
import com.magicjinn.chronos.core.git.NativeGit;
import com.magicjinn.cloudintegration.CloudSync;

/**
 * Version-agnostic backup implementation.
 * <p>
 * Minecraft-specific work (world flush, save pause/resume, chat) runs only on
 * the
 * server tick via {@link #tickBackupTracker()} and related drains. Copy, prune,
 * zip,
 * and retention trimming run on a dedicated worker thread that must not call
 * into
 * Minecraft APIs. The worker may finalize when ticks are frozen, but only by
 * queueing restore/chat for the next tick.
 */
public final class Backupper {
    private static final String CACHE_FOLDER_NAME = ".cache";
    /**
     * Scratch output for speedtest backups. Dot-prefixed so cloud sync skips it.
     */
    private static final String SPEEDTEST_FOLDER_NAME = ".speedtest";

    private static Path chronosFolder;
    private static Path cacheFolder;
    private static Path speedtestFolder;

    /** Whether an in-flight copy / prune / zip work should stop. */
    private static volatile boolean shutdownRequested;

    /**
     * User cancel: abort in-flight backup work ({@link #shouldAbortBackupWork()})
     * and/or end an active {@link #speedtest} session. Cleared when a standalone
     * backup finishes unless a speedtest is still running
     */
    private static volatile boolean backupCancelRequested;

    /**
     * Whether a backup run is in progress (from {@link #tryBeginBackup} until
     * finalize clears the claim).
     */
    private static final AtomicBoolean backupRunActive = new AtomicBoolean(false);

    /**
     * Whether a {@link #speedtest} session is in progress (excludes per-backup
     * {@link #backupRunActive}).
     */
    private static final AtomicBoolean speedtestSessionActive = new AtomicBoolean(false);

    private static volatile InFlightBackup inFlightBackup;
    private static volatile SpeedtestSession activeSpeedtest;
    private static volatile PendingBackupBegin pendingBackupBegin;
    /**
     * Autosave restore deferred when finalize ran off the server thread (e.g. while
     * pause-when-empty froze ticks). Drained on the next server-thread Chronos
     * entry.
     */
    private static volatile PendingAutosaveRestore pendingAutosaveRestore;

    /**
     * Chat deferred when finalize runs on the backup worker. Command dispatch must
     * not run off the server thread (can deadlock or freeze a busy integrated
     * server). Drained by {@link #tickBackupTracker()}.
     */
    private static final ConcurrentLinkedQueue<PendingServerChat> pendingServerChats = new ConcurrentLinkedQueue<PendingServerChat>();

    static boolean isShutdownRequested() {
        return shutdownRequested || Thread.currentThread().isInterrupted();
    }

    /**
     * Whether shutdown, user cancel or interrupt should stop running backup.
     */
    static boolean shouldAbortBackupWork() {
        return shutdownRequested
                || backupCancelRequested
                || Thread.currentThread().isInterrupted();
    }

    /**
     * Whether a backup run is currently active.
     */
    public static boolean isBackupRunActive() {
        return backupRunActive.get();
    }

    static boolean hasPendingBackupBegin() {
        return pendingBackupBegin != null;
    }

    static boolean hasPendingAutosaveRestore() {
        return pendingAutosaveRestore != null;
    }

    /**
     * Whether a speedtest session is currently active.
     */
    public static boolean isSpeedtestSessionActive() {
        return speedtestSessionActive.get();
    }

    /**
     * Sets {@link #backupCancelRequested} when a backup run or a speedtest session
     * is active so in-flight work aborts and/or the speedtest loop stops.
     *
     * @return {@code true} if that cancel signal was applied
     */
    public static boolean requestCancelInFlightBackup() {
        if (backupRunActive.get() || speedtestSessionActive.get()) {
            backupCancelRequested = true;
            PendingBackupBegin pending = pendingBackupBegin;
            pendingBackupBegin = null;
            // PAUSE may already have disabled autosave before START claimed a worker.
            if (pending != null && pending.savesPaused) {
                queueAutosaveRestore(
                        pending.context.getWorldController(),
                        pending.context.getServerHandle(),
                        pending.context);
            }
            InFlightBackup run = inFlightBackup;
            if (run != null) {
                Thread worker = run.workerThread;
                if (worker != null) {
                    worker.interrupt();
                }
            }
            return true;
        }
        return false;
    }

    /**
     * Claims the speedtest session before queueing work on {@link Scheduler}'s
     * executor.
     *
     * @return {@code false} when a backup or speedtest is already active
     */
    public static boolean tryBeginSpeedtestSession() {
        if (backupRunActive.get()) {
            return false;
        }
        return speedtestSessionActive.compareAndSet(false, true);
    }

    /**
     * Starts a non-blocking speedtest session. Progress is driven by
     * {@link #tickSpeedtestSession()} on the server thread.
     */
    public static void beginSpeedtestSession(BackupRuntimeContext context, int seconds) {
        if (context == null) {
            ChronosLogger.warn("Speedtest skipped: runtime context is unavailable.");
            speedtestSessionActive.set(false);
            return;
        }
        if (!speedtestSessionActive.get()) {
            ChronosLogger.warn("Speedtest skipped: session was not claimed.");
            return;
        }
        backupCancelRequested = false;
        SpeedtestSession session = new SpeedtestSession();
        session.context = context;
        session.startNanos = System.nanoTime();
        session.endNanos = session.startNanos + seconds * 1_000_000_000L;
        activeSpeedtest = session;
    }

    /**
     * Advances an active speedtest session. Call from the server thread each tick.
     */
    public static void tickSpeedtestSession() {
        SpeedtestSession session = activeSpeedtest;
        if (session == null) {
            return;
        }

        if (backupCancelRequested || isShutdownRequested()) {
            finishSpeedtestSession(session, true);
            return;
        }

        if (session.waitingForBackup) {
            if (isBackupRunActive() || hasPendingBackupBegin()) {
                return;
            }
            if (session.lastBackupSucceeded) {
                session.backups++;
            }
            session.waitingForBackup = false;
            session.lastBackupSucceeded = false;
            if (session.expired || System.nanoTime() >= session.endNanos) {
                finishSpeedtestSession(session, false);
                return;
            }
        }

        if (System.nanoTime() >= session.endNanos) {
            if (isBackupRunActive() || hasPendingBackupBegin()) {
                session.expired = true;
                return;
            }
            finishSpeedtestSession(session, false);
            return;
        }

        // Folia shares one AsyncWorldPrep slot for flush and autosave restore.
        // Starting the next backup before restore finishes thrash-restarts both.
        if (!isBackupRunActive() && !hasPendingBackupBegin() && !hasPendingAutosaveRestore()) {
            tryBeginBackup(session.context);
        }
        if (isBackupRunActive() || hasPendingBackupBegin()) {
            session.waitingForBackup = true;
        }
    }

    private static void finishSpeedtestSession(SpeedtestSession session, boolean stoppedEarly) {
        activeSpeedtest = null;
        speedtestSessionActive.set(false);
        backupCancelRequested = false;

        long duration = System.nanoTime() - session.startNanos;
        String suffix = stoppedEarly ? " (stopped by /chronos cancel)" : "";
        String averages = session.backups > 0
                ? String.format(Locale.ROOT, ", average duration per backup: %.2f s",
                        (duration / 1_000_000_000.0) / session.backups)
                : "";
        String summary = "Speedtest finished" + suffix + " in " + formatBackupDurationNanos(session.startNanos) + ": "
                + session.backups
                + " successful backup(s)"
                + averages;
        session.context.logInfo(summary);
        session.context.sendChat(summary);
        cleanupSpeedtestFolder(session.context);
        // Catch-up for any sync deferred during the burst.
        // Note that speedtest themselves are not uploaded.
        CloudSync.requestSync();
    }

    /**
     * Clears the shutdown flag when a new world session starts (after a prior
     * stop).
     */
    static void clearShutdownRequest() {
        shutdownRequested = false;
        backupCancelRequested = false;
        backupRunActive.set(false);
        speedtestSessionActive.set(false);
        inFlightBackup = null;
        activeSpeedtest = null;
        pendingBackupBegin = null;
        pendingAutosaveRestore = null;
        pendingServerChats.clear();
    }

    /**
     * Lists git backup tags for the active world (newest first). Empty when the
     * repo does not exist yet.
     */
    public static List<String> listGitBackupTags() throws IOException {
        Path worktree = activeWorldBackupDir();
        if (worktree == null || !Files.isDirectory(worktree.resolve(".git")))
            return Collections.emptyList();

        return GitBackupEngine.listSnapshots(worktree);
    }

    /**
     * Lists zip/folder Chronos backup artifact names for the active world
     * (newest first). Empty when the world backup folder is missing.
     */
    public static List<String> listLocalBackupNames() throws IOException {
        Path worldBackupDir = activeWorldBackupDir();
        if (worldBackupDir == null || !Files.isDirectory(worldBackupDir))
            return Collections.emptyList();

        String worldName = worldBackupDir.getFileName().toString();
        List<Path> backups = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(worldBackupDir)) {
            for (Path p : ds) {
                String name = p.getFileName().toString();
                if (!ChronosBackupArtifacts.isChronosBackupName(name, worldName))
                    continue;
                if (Files.isRegularFile(p) && ChronosBackupArtifacts.isArchiveFileName(name))
                    backups.add(p);
                else if (Files.isDirectory(p))
                    backups.add(p);
            }
        }
        backups.sort(Comparator.comparingLong(
                (Path p) -> ChronosBackupArtifacts.timestampSortKey(p.getFileName().toString()))
                .reversed());
        List<String> names = new ArrayList<>(backups.size());
        for (Path p : backups)
            names.add(p.getFileName().toString());
        return names;
    }

    /**
     * Exports a git backup tag into {@code backups/exported/{tag}} and
     * returns that path. Does not touch the live world.
     */
    public static Path exportGitBackup(String tagOrId) throws IOException {
        if (Config.getCompressionMethod() != CompressionMethod.GIT)
            throw new IOException("compressionMethod is not \"git\"");

        Path worktree = activeWorldBackupDir();
        if (worktree == null)
            throw new IOException("No active world backup folder");

        String tag = GitBackupRepository.tagNameForBackupId(tagOrId);
        String safeTag = ChronosBackupArtifacts.sanitizeWorldDirName(tag);
        Path dest = chronosFolder
                .resolve(ChronosBackupArtifacts.EXPORTED_FOLDER_NAME)
                .resolve(safeTag);

        return GitBackupEngine.exportSnapshot(worktree, tag, dest);
    }

    /** Active world's backup folder under {@link #chronosFolder}, or null. */
    private static Path activeWorldBackupDir() {
        if (chronosFolder == null)
            return null;

        BackupRuntimeContext ctx = Scheduler.tryGetRuntimeContext();
        if (ctx == null)
            return null;

        return chronosFolder.resolve(ChronosBackupArtifacts.sanitizeWorldDirName(ctx.getWorldName()));
    }

    public static void InitializeBackupper() {
        refreshBackupPaths(true);
        ChronosLogger.info("Backupper is ready and on standby...");
    }

    /**
     * Re-resolve backup / cache / speedtest roots from the current config.
     * In-flight backups already snapshot their paths on {@link InFlightBackup}.
     */
    public static void refreshBackupPaths() {
        refreshBackupPaths(false);
    }

    private static void refreshBackupPaths(boolean clearStaleSpeedtest) {
        // Safer implementation of resolving the backup folder name
        // (previously RunningDirectory.resolve())
        chronosFolder = ChronosBackupArtifacts.resolveBackupFolder(
                Core.RunningDirectory, Config.getBackupFolderName());
        cacheFolder = chronosFolder.resolve(CACHE_FOLDER_NAME);
        speedtestFolder = chronosFolder.resolve(SPEEDTEST_FOLDER_NAME);
        // Create the chronos folder if it doesn't exist
        try {
            Files.createDirectories(chronosFolder);
            Files.createDirectories(cacheFolder);
            hideDotFolderQuietly(cacheFolder);
            if (clearStaleSpeedtest && !isSpeedtestSessionActive()) {
                // Leftover speedtest scratch from a crashed prior run (and rename-aside
                // orphans).
                cleanupSpeedtestFolder(null);
                sweepSpeedtestDeleteOrphans();
            }
        } catch (IOException e) {
            ChronosLogger.error("Failed to create chronos folder: " + e.getMessage());
        }
    }

    /**
     * Starts a backup on the current (server) thread: validates paths, flushes the
     * world, pauses automatic saves, then hands copy/prune/zip work to a worker
     * thread. Completion is handled by {@link #tickBackupTracker()} or by the
     * worker when ticks are frozen (pause-when-empty).
     *
     * @return {@code true} when backup work was started
     */
    public static boolean tryBeginBackup(BackupRuntimeContext context) {
        if (context == null) {
            ChronosLogger.warn("Backupper skipped: runtime context is unavailable.");
            return false;
        }
        if (isShutdownRequested()) {
            context.logInfo("Chronos backup skipped: shutdown in progress.");
            return false;
        }

        PendingBackupBegin pending = pendingBackupBegin;
        if (pending != null) {
            if (pending.context != context) {
                pendingBackupBegin = null;
                pending = null;
            } else {
                return pending.tick();
            }
        }

        pending = new PendingBackupBegin(context);
        pendingBackupBegin = pending;
        return pending.tick();
    }

    private static void clearPendingBackupBegin() {
        pendingBackupBegin = null;
    }

    private static final class PendingBackupBegin {
        private enum Phase {
            FLUSH,
            RESOLVE,
            PAUSE,
            START
        }

        private final BackupRuntimeContext context;
        private Phase phase = Phase.FLUSH;
        private boolean flushLogged;
        private boolean pauseLogged;
        /** True after PAUSE successfully disabled autosave. */
        private boolean savesPaused;
        private SaveRootDiscovery.BackupScope scope;

        private PendingBackupBegin(BackupRuntimeContext context) {
            this.context = context;
        }

        private boolean tick() {
            BackupWorldController worldController = context.getWorldController();
            Object serverHandle = context.getServerHandle();

            while (true) {
                switch (phase) {
                    case FLUSH:
                        if (worldController != null) {
                            if (!flushLogged) {
                                context.logInfo("Chronos backups: flushing world to disk...");
                                flushLogged = true;
                            }
                            if (!worldController.prepareWorldFlush(serverHandle)) {
                                return false;
                            }
                        }
                        phase = Phase.RESOLVE;
                        break;
                    case RESOLVE:
                        try {
                            scope = SaveRootDiscovery.resolve(context);
                        } catch (IOException e) {
                            context.logError("Backupper skipped: " + e.getMessage());
                            clearPendingBackupBegin();
                            return false;
                        }
                        Path worldPath = scope.snapshotLayoutRoot();
                        if (!Files.isDirectory(worldPath)) {
                            context.logError("Backupper skipped: world path does not exist -> " + worldPath);
                            clearPendingBackupBegin();
                            return false;
                        }
                        if (scope.discoveredByScan()) {
                            context.logInfo(
                                    "Chronos backups: discovered "
                                            + scope.saveContainers().size()
                                            + " save container(s) under run directory.");
                        }
                        phase = Phase.PAUSE;
                        break;
                    case PAUSE:
                        if (worldController != null) {
                            if (!pauseLogged) {
                                context.logInfo("Chronos backups: pausing automatic saves...");
                                pauseLogged = true;
                            }
                            if (!worldController.preparePauseSaves(serverHandle, true)) {
                                return false;
                            }
                            savesPaused = true;
                        }
                        phase = Phase.START;
                        break;
                    case START:
                        if (!backupRunActive.compareAndSet(false, true)) {
                            String message = "Backup skipped: another backup is already running.";
                            ChronosLogger.warn(message);
                            context.sendChat(message);
                            abortPendingBeginAfterPause(worldController, serverHandle, context, savesPaused);
                            return false;
                        }
                        if (backupCancelRequested) {
                            context.logInfo("Chronos backup skipped: cancel in progress.");
                            releaseBackupRunClaim();
                            abortPendingBeginAfterPause(worldController, serverHandle, context, savesPaused);
                            return false;
                        }
                        // Worker owns autosave restore from here.
                        savesPaused = false;
                        clearPendingBackupBegin();
                        return startBackupWorker(context, scope, worldController, serverHandle);
                    default:
                        throw new IllegalStateException("Unknown backup prep phase: " + phase);
                }
            }
        }
    }

    private static void abortPendingBeginAfterPause(
            BackupWorldController worldController,
            Object serverHandle,
            BackupRuntimeContext context,
            boolean savesPaused) {
        clearPendingBackupBegin();
        if (savesPaused) {
            queueAutosaveRestore(worldController, serverHandle, context);
        }
    }

    private static void queueAutosaveRestore(
            BackupWorldController worldController,
            Object serverHandle,
            BackupRuntimeContext context) {
        if (worldController == null || context == null) {
            return;
        }
        pendingAutosaveRestore = new PendingAutosaveRestore(worldController, serverHandle, context);
    }

    private static boolean startBackupWorker(
            BackupRuntimeContext context,
            SaveRootDiscovery.BackupScope scope,
            BackupWorldController worldController,
            Object serverHandle) {
        Path worldPath = scope.snapshotLayoutRoot();

        final ModConfig configSnapshot = Config.snapshot();
        final CompressionMethod compressionMethod = configSnapshot.compressionMethod;
        final String safeWorldDirName = ChronosBackupArtifacts.sanitizeWorldDirName(context.getWorldName());
        final boolean speedtestArtifact = isSpeedtestSessionActive();
        final Path worldBackupDir = speedtestArtifact
                ? speedtestFolder.resolve(safeWorldDirName)
                : chronosFolder.resolve(safeWorldDirName);
        // Milliseconds keep rapid successive backups (e.g. speedtests) distinct.
        final String backupId = ChronosBackupArtifacts.newBackupId(context.getWorldName());

        final Path zipOutputPath;
        final Path cacheSnapshotPath;
        final Path folderOutputPath;
        final String backupIdForRun = backupId;
        if (compressionMethod.usesArchiveCache()) {
            cacheSnapshotPath = cacheFolder.resolve(backupId);
            zipOutputPath = worldBackupDir.resolve(
                    compressionMethod == CompressionMethod.SEVENZ
                            ? ChronosBackupArtifacts.sevenZFileName(backupId)
                            : ChronosBackupArtifacts.zipFileName(backupId));
            folderOutputPath = null;
        } else if (compressionMethod == CompressionMethod.GIT) {
            // Persistent per-world Git worktree (incremental commits + tags).
            cacheSnapshotPath = null;
            zipOutputPath = null;
            folderOutputPath = worldBackupDir;
        } else {
            cacheSnapshotPath = null;
            zipOutputPath = null;
            folderOutputPath = worldBackupDir.resolve(backupId);
        }

        InFlightBackup run = new InFlightBackup();
        run.context = context;
        run.configSnapshot = configSnapshot;
        run.compressionMethod = compressionMethod;
        run.worldBackupDir = worldBackupDir;
        run.speedtestArtifact = speedtestArtifact;
        run.zipOutputPath = zipOutputPath;
        run.cacheSnapshotPath = cacheSnapshotPath;
        run.folderOutputPath = folderOutputPath;
        run.backupId = backupIdForRun;
        run.worldPath = worldPath;
        run.saveContainers = scope.saveContainers();
        run.worldController = worldController;
        run.serverHandle = serverHandle;
        run.backupStartNanos = System.nanoTime();
        // PAUSE already ran. Mark before any fallible setup so finalize restores autosave.
        if (run.worldController != null) {
            run.attemptedSavingPause = true;
        }

        try {
            Files.createDirectories(worldBackupDir);
            Files.createDirectories(cacheFolder);
            if (speedtestArtifact) {
                Files.createDirectories(speedtestFolder);
                hideDotFolderQuietly(speedtestFolder);
            }

            context.logInfo("Chronos backup started for world " + context.getWorldName() + " -> " + worldPath);
            context.sendChat("Backup started for " + context.getWorldName());

            inFlightBackup = run;
            Thread worker = new Thread(() -> runHeavyBackupWork(run), "Chronos-Backup-Worker");
            run.workerThread = worker;
            worker.start();
            return true;
        } catch (Throwable t) {
            tryFinalizeInFlightBackup(run, t, false);
            return false;
        }
    }

    /**
     * Server-thread progress for in-flight backups, deferred autosave restore, and
     * deferred chat. Safe to call from Chronos commands while the server is
     * empty-paused.
     */
    public static void tickBackupTracker() {
        drainPendingAutosaveRestore();
        drainPendingServerChats();

        InFlightBackup run = inFlightBackup;
        if (run == null) {
            drainPendingServerChats();
            return;
        }

        if (run.copyComplete && run.attemptedSavingPause && !run.savesRestoredOnMainThread) {
            run.context.logInfo("Chronos backups: restoring automatic saves...");
            if (run.worldController != null
                    && !run.worldController.preparePauseSaves(run.serverHandle, false)) {
                drainPendingServerChats();
                return;
            }
            run.attemptedSavingPause = false;
            run.savesRestoredOnMainThread = true;
        }

        if (!run.workerFinished) {
            drainPendingServerChats();
            return;
        }

        tryFinalizeInFlightBackup(run, run.workerError, false);
        drainPendingServerChats();
    }

    /**
     * Queue a chat line for delivery on the server tick. Safe from any thread.
     */
    public static void enqueueServerChat(BackupRuntimeContext context, String message) {
        if (context == null || message == null || message.isEmpty())
            return;

        pendingServerChats.offer(new PendingServerChat(context, message));
    }

    private static void drainPendingAutosaveRestore() {
        PendingAutosaveRestore pending = pendingAutosaveRestore;
        if (pending == null) {
            return;
        }
        if (!pending.restoreLogged) {
            pending.context.logInfo("Chronos backups: restoring automatic saves...");
            pending.restoreLogged = true;
        }
        if (!pending.worldController.preparePauseSaves(pending.serverHandle, false)) {
            return;
        }
        pendingAutosaveRestore = null;
    }

    /**
     * Delivers queued chat on the server thread. Call at the end of Chronos
     * tick/command entry so same-tick messages (e.g. "Backup started") appear.
     */
    public static void flushPendingServerChats() {
        drainPendingServerChats();
    }

    private static void drainPendingServerChats() {
        PendingServerChat chat;
        // Work through the queue one at a time, sending on the server thread
        while ((chat = pendingServerChats.poll()) != null) {
            chat.context.deliverChat(chat.message);
        }
    }

    private static void queueAutosaveRestoreAfterFinalize(InFlightBackup run, boolean deferAutosaveRestore) {
        if (!run.attemptedSavingPause || run.worldController == null || run.savesRestoredOnMainThread)
            return;

        if (deferAutosaveRestore) {
            // Worker must not toggle noSave / executeBlocking. Drain on next tick.
            queueAutosaveRestore(run.worldController, run.serverHandle, run.context);
            return;
        }

        run.worldController.setWorldSavingDisabled(run.serverHandle, false);
        run.savesRestoredOnMainThread = true;
        run.attemptedSavingPause = false;
    }

    private static void pruneSnapshotSaveRoots(InFlightBackup run, Path snapshotRoot) throws IOException {
        ModConfig cfg = run.configOrDefaults();
        int pruneSeconds = cfg.pruneTimeRequirementSeconds;
        int pruneThreads = Math.max(0, cfg.pruneMaxWorkerThreads);
        for (Path sourceRoot : run.saveContainers) {
            Path snapshotSaveRoot = SaveRootDiscovery.snapshotPathForSourceRoot(
                    run.worldPath, sourceRoot, snapshotRoot);
            RustPrunerBridge.pruneWorld(
                    snapshotSaveRoot,
                    pruneSeconds,
                    pruneThreads);
        }
    }

    private static void runHeavyBackupWork(InFlightBackup run) {
        try {
            ModConfig cfg = run.configOrDefaults();
            Path layoutRootAbs = run.worldPath.toAbsolutePath().normalize();
            List<String> blacklist = cfg.copyBlacklist != null
                    ? cfg.copyBlacklist
                    : Collections.<String>emptyList();
            int pruneThreads = Math.max(0, cfg.pruneMaxWorkerThreads);

            if (run.compressionMethod == CompressionMethod.GIT) {
                run.context.logInfo(
                        "Chronos backups: incremental git backup"
                                + (cfg.allowNativeGit && NativeGit.isAvailable()
                                        ? " (native git)"
                                        : " (bundled gitoxide)")
                                + "...");
                boolean committed = GitBackupEngine.runIncrementalBackup(
                        run.context,
                        layoutRootAbs,
                        run.saveContainers,
                        run.folderOutputPath,
                        run.backupId);
                run.gitBackupSkippedUnchanged = !committed;
                // Duration / completion exclude remote push (kicked off after announce, like
                // Drive sync).
                run.durationEndNanos = System.nanoTime();
                run.copyComplete = true;
                if (shouldAbortBackupWork())
                    throw new InterruptedIOException("Backup aborted");

                run.backupFinishedSuccessfully = true;
            } else {
                if (run.compressionMethod.usesArchiveCache()) {
                    run.context.logInfo("Chronos backups: copying world into cache (this can take a while)...");
                    assertCacheOutsideSaveContainers(run.saveContainers, layoutRootAbs, run.cacheSnapshotPath);
                    deleteDirectory(run.cacheSnapshotPath);
                    Files.createDirectories(run.cacheSnapshotPath);
                    int[] outCopied = new int[1];
                    copySaveContainersToSnapshot(
                            layoutRootAbs,
                            run.saveContainers,
                            run.cacheSnapshotPath,
                            blacklist,
                            pruneThreads,
                            outCopied);
                    run.context.logInfo(
                            "Chronos backups: finished copying " + outCopied[0] + " files into cache.");
                    run.worldBytes = directorySizeBytes(run.cacheSnapshotPath);
                } else {
                    run.context.logInfo(
                            "Chronos backups: copying world to backup folder...");
                    assertCacheOutsideSaveContainers(run.saveContainers, layoutRootAbs, run.folderOutputPath);
                    deleteDirectory(run.folderOutputPath);
                    Files.createDirectories(run.folderOutputPath);
                    int[] outCopied = new int[1];
                    copySaveContainersToSnapshot(
                            layoutRootAbs,
                            run.saveContainers,
                            run.folderOutputPath,
                            blacklist,
                            pruneThreads,
                            outCopied);
                    run.context.logInfo(
                            "Chronos backups: finished copying " + outCopied[0]
                                    + " files into backup folder.");
                    run.worldBytes = directorySizeBytes(run.folderOutputPath);
                }

                run.copyComplete = true;

                if (shouldAbortBackupWork())
                    throw new InterruptedIOException("Backup aborted");

                Path snapshotRoot = run.compressionMethod.usesArchiveCache()
                        ? run.cacheSnapshotPath
                        : run.folderOutputPath;
                if (run.compressionMethod.usesArchiveCache()) {
                    boolean sevenZ = run.compressionMethod == CompressionMethod.SEVENZ;
                    String archiveLabel = sevenZ ? "7z" : "zip";
                    if (cfg.pruneChunks) {
                        run.context.logInfo(
                                "Chronos backups: pruning snapshot and writing " + archiveLabel + "...");
                        Files.deleteIfExists(run.zipOutputPath);
                        boolean singleSaveContainer = run.saveContainers.size() == 1
                                && SaveRootDiscovery.snapshotPathForSourceRoot(
                                        run.worldPath, run.saveContainers.get(0), snapshotRoot)
                                        .equals(snapshotRoot);
                        if (singleSaveContainer) {
                            if (sevenZ) {
                                RustPrunerBridge.pruneWorldToSevenZ(
                                        snapshotRoot,
                                        run.zipOutputPath,
                                        cfg.pruneTimeRequirementSeconds,
                                        pruneThreads);
                            } else {
                                RustPrunerBridge.pruneWorldToZip(
                                        snapshotRoot,
                                        run.zipOutputPath,
                                        cfg.pruneTimeRequirementSeconds,
                                        pruneThreads);
                            }
                        } else {
                            pruneSnapshotSaveRoots(run, snapshotRoot);
                            writeArchiveSnapshot(snapshotRoot, run.zipOutputPath, sevenZ, 0, pruneThreads);
                        }
                    } else {
                        run.context.logInfo("Chronos backups: snapshot pruning disabled by config.");
                        run.context.logInfo("Chronos backups: writing " + archiveLabel + " archive...");
                        writeArchiveSnapshot(
                                run.cacheSnapshotPath, run.zipOutputPath, sevenZ, 0, pruneThreads);
                    }
                    run.archiveBytes = Files.size(run.zipOutputPath);
                } else if (cfg.pruneChunks) {
                    run.context.logInfo("Chronos backups: pruning snapshot in backup folder...");
                    pruneSnapshotSaveRoots(run, snapshotRoot);
                    run.archiveBytes = directorySizeBytes(run.folderOutputPath);
                } else {
                    run.context.logInfo("Chronos backups: snapshot pruning disabled by config.");
                    run.archiveBytes = run.worldBytes;
                }

                run.backupFinishedSuccessfully = true;
                // Speedtest writes under .speedtest and must not trim real retention.
                // When cloud sync is enabled, defer local trim until after a successful
                // upload pass so retention cannot delete backups that never reached Drive.
                if (!run.speedtestArtifact && !cfg.googleDriveEnabled) {
                    trimOldBackupsAfterNewSuccess(
                            run.worldBackupDir, cfg.maxStoredBackups, run.context);
                }
            }
        } catch (InterruptedIOException e) {
            if (shutdownRequested) {
                run.context.logInfo("Chronos backup aborted (shutdown).");
            } else {
                run.context.logInfo("Chronos backup aborted (cancelled).");
                run.announceUserCancelInChat = true;
            }
        } catch (Throwable t) {
            run.workerError = t;
        } finally {
            run.workerFinished = true;
            // Prefer completing even when pause-when-empty has frozen ticks.
            tryFinalizeInFlightBackup(run, run.workerError, true);
        }
    }

    /**
     * Claims exclusive finalize ownership for {@code run}.
     * {@code deferAutosaveRestore}
     * must be true when calling from the backup worker so we never block on
     * {@code executeBlocking} while the server is empty-paused.
     */
    private static boolean tryFinalizeInFlightBackup(
            InFlightBackup run, Throwable startupFailure, boolean deferAutosaveRestore) {
        if (!run.finalizeClaimed.compareAndSet(false, true)) {
            return false;
        }
        finalizeInFlightBackup(run, startupFailure, deferAutosaveRestore);
        return true;
    }

    private static void finalizeInFlightBackup(
            InFlightBackup run, Throwable startupFailure, boolean deferAutosaveRestore) {
        SpeedtestSession speedtest = activeSpeedtest;
        if (speedtest != null && speedtest.waitingForBackup) {
            speedtest.lastBackupSucceeded = run.backupFinishedSuccessfully;
        }

        boolean backupFinishedSuccessfully = run.backupFinishedSuccessfully;
        boolean announceUserCancelInChat = run.announceUserCancelInChat;

        // Queue autosave restore before chat or other work that might hang the worker.
        // Off-thread command dispatch must not block restore from being requested.
        queueAutosaveRestoreAfterFinalize(run, deferAutosaveRestore);

        try {
            if (startupFailure != null && !run.workerFinished) {
                String detail = startupFailure.getMessage();
                if (detail == null || detail.isEmpty())
                    detail = startupFailure.getClass().getName();

                run.context.logError("Chronos backup failed: " + detail);
                run.context.sendChat("Backup failed. Check server logs for details.");
                startupFailure.printStackTrace();
                return;
            }

            if (run.workerError != null) {
                Throwable t = run.workerError;
                String detail = t.getMessage();
                if (detail == null || detail.isEmpty())
                    detail = t.getClass().getName();

                run.context.logError("Chronos backup failed: " + detail);
                run.context.sendChat("Backup failed. Check server logs for details.");
                t.printStackTrace();
                return;
            }

            if (backupFinishedSuccessfully) {
                final String duration = formatBackupDuration(run);
                if (run.gitBackupSkippedUnchanged) {
                    run.context.logInfo(
                            "Chronos git backup skipped in " + duration + " (unchanged): "
                                    + run.folderOutputPath);
                    run.context.sendChat("Backup skipped: no changes since last snapshot.");
                } else {
                    if (run.compressionMethod.usesArchiveCache()) {
                        run.context.logInfo(
                                "Chronos backup completed in " + duration + ": " + run.zipOutputPath);
                    } else if (run.compressionMethod == CompressionMethod.GIT) {
                        run.context.logInfo(
                                "Chronos git backup completed in " + duration + ": " + run.folderOutputPath
                                        + " tag=" + GitBackupRepository.tagNameForBackupId(run.backupId));
                    } else {
                        run.context.logInfo(
                                "Chronos backup completed in " + duration + ": " + run.folderOutputPath);
                    }

                    String backupFinishedSummary = "Backup completed in " + duration + ".";
                    // In git mode, size is not calculated in the traditional sense, so we don't
                    // need to show the size change
                    if (run.compressionMethod != CompressionMethod.GIT) {
                        backupFinishedSummary += " (" + formatByteSize(run.worldBytes) + " ➔ "
                                + formatByteSize(run.archiveBytes) + ")";
                    }
                    run.context.sendChat(backupFinishedSummary);

                    // Skip sync if a speedtest is in progress
                    if (!isSpeedtestSessionActive())
                        CloudSync.requestSync();
                    // Git worktrees sync via Google Drive like zip/none. Native git push is
                    // disabled for now.
                }
            }
        } finally {
            if (!backupFinishedSuccessfully) {
                if (run.zipOutputPath != null) {
                    try {
                        Files.deleteIfExists(run.zipOutputPath);
                    } catch (IOException e) {
                        run.context.logError(
                                "Chronos backups: could not remove incomplete archive "
                                        + run.zipOutputPath
                                        + ": "
                                        + e.getMessage());
                    }
                }
                // Never delete a git worktree on failure
                if (run.folderOutputPath != null
                        && run.compressionMethod != CompressionMethod.GIT) {
                    try {
                        deleteDirectory(run.folderOutputPath);
                    } catch (IOException e) {
                        run.context.logError(
                                "Chronos backups: could not remove incomplete folder backup "
                                        + run.folderOutputPath
                                        + ": "
                                        + e.getMessage());
                    }
                }
            }
            boolean snapshotCacheRemoved = true;
            if (run.cacheSnapshotPath != null) {
                try {
                    deleteDirectory(run.cacheSnapshotPath);
                } catch (IOException e) {
                    snapshotCacheRemoved = false;
                    run.context.logError(
                            "Chronos backup cleanup failed for "
                                    + run.cacheSnapshotPath
                                    + ": "
                                    + e.getMessage());
                }
            }
            if (announceUserCancelInChat) {
                if (snapshotCacheRemoved) {
                    run.context.sendChat(
                            "Backup cancelled. The run has fully stopped. Working snapshot files were cleared and"
                                    + " any incomplete backup output was removed.");
                } else {
                    run.context.sendChat(
                            "Backup cancelled. The run has stopped, but cleaning up temporary snapshot files"
                                    + " failed. Check the server log.");
                }
            }

            inFlightBackup = null;
            releaseBackupRunClaim();
            // Cancel ends the session before the worker finishes. Wipe leftovers once the
            // run clears.
            if (run.speedtestArtifact && !isSpeedtestSessionActive())
                cleanupSpeedtestFolder(run.context);
        }
    }

    private static void releaseBackupRunClaim() {
        backupCancelRequested = false;
        backupRunActive.set(false);
    }

    private static void hideDotFolderQuietly(Path folder) {
        try {
            Files.setAttribute(folder, "dos:hidden", true, java.nio.file.LinkOption.NOFOLLOW_LINKS);
        } catch (IOException | UnsupportedOperationException ex) {
            // Non-Windows or unsupported. Fine to leave visible.
        }
    }

    /** Removes speedtest output */
    private static void cleanupSpeedtestFolder(BackupRuntimeContext context) {
        if (speedtestFolder == null || !Files.exists(speedtestFolder))
            return;

        Path toDelete = speedtestFolder;
        try {
            // Rename aside first so the next speedtest always gets a clean path even when
            // Windows still holds a lock on a freshly written git object.
            Path doomed = speedtestFolder.resolveSibling(
                    SPEEDTEST_FOLDER_NAME + ".deleting-" + System.nanoTime());
            try {
                Files.move(speedtestFolder, doomed);
                toDelete = doomed;
            } catch (IOException ignored) {
                // Delete in place if rename is also blocked.
            }
            deleteDirectory(toDelete);
        } catch (IOException e) {
            String detail = "Chronos speedtest: could not remove scratch folder "
                    + toDelete + ": " + e.getMessage();
            if (context != null) {
                context.logError(detail);
            } else {
                ChronosLogger.error(detail);
            }
        }
    }

    /** Best-effort removal of {@code .speedtest.deleting-*} leftovers. */
    private static void sweepSpeedtestDeleteOrphans() {
        if (chronosFolder == null || !Files.isDirectory(chronosFolder))
            return;

        try (DirectoryStream<Path> stream = Files.newDirectoryStream(chronosFolder)) {
            for (Path child : stream) {
                String name = child.getFileName().toString();
                if (name.startsWith(SPEEDTEST_FOLDER_NAME + ".deleting-") && Files.isDirectory(child)) {
                    try {
                        deleteDirectory(child);
                    } catch (IOException ignored) {
                        // Antivirus / Explorer may still hold files. Next startup retries.
                    }
                }
            }
        } catch (IOException ignored) {
            // Listing failed. Non-fatal.
        }
    }

    private Backupper() {
    }

    private static final class InFlightBackup {
        BackupRuntimeContext context;
        /** Config when this backup started. Live reloads must not affect it. */
        ModConfig configSnapshot;
        CompressionMethod compressionMethod;
        Path worldBackupDir;
        /**
         * True when this run wrote under {@link #speedtestFolder} instead of real
         * backups.
         */
        boolean speedtestArtifact;
        Path zipOutputPath;
        Path cacheSnapshotPath;
        Path folderOutputPath;
        /** Backup id / git tag base for this run. */
        String backupId;
        Path worldPath;
        List<Path> saveContainers = Collections.emptyList();
        BackupWorldController worldController;
        Object serverHandle;
        long backupStartNanos;
        /**
         * When non-zero, reported backup duration ends here instead of at finalize
         * time. To prevent printing a wrong duration (that includes sync/push time)
         */
        long durationEndNanos;
        /** Copied world bytes after blacklist filter, before prune/compress. */
        long worldBytes;
        /** Final backup artifact bytes (archive file or folder snapshot). */
        long archiveBytes;
        boolean attemptedSavingPause;
        volatile boolean copyComplete;
        volatile boolean savesRestoredOnMainThread;
        final AtomicBoolean finalizeClaimed = new AtomicBoolean(false);
        volatile boolean workerFinished;
        volatile boolean backupFinishedSuccessfully;
        /**
         * Git mode only. Scan found no changes, so commit/tag/CloudSync were skipped.
         */
        volatile boolean gitBackupSkippedUnchanged;
        volatile boolean announceUserCancelInChat;
        volatile Throwable workerError;
        Thread workerThread;

        ModConfig configOrDefaults() {
            return configSnapshot != null ? configSnapshot : new ModConfig();
        }
    }

    private static final class PendingAutosaveRestore {
        final BackupWorldController worldController;
        final Object serverHandle;
        final BackupRuntimeContext context;
        boolean restoreLogged;

        PendingAutosaveRestore(
                BackupWorldController worldController,
                Object serverHandle,
                BackupRuntimeContext context) {
            this.worldController = worldController;
            this.serverHandle = serverHandle;
            this.context = context;
        }
    }

    private static final class PendingServerChat {
        final BackupRuntimeContext context;
        final String message;

        PendingServerChat(BackupRuntimeContext context, String message) {
            this.context = context;
            this.message = message;
        }
    }

    private static final class SpeedtestSession {
        BackupRuntimeContext context;
        long startNanos;
        long endNanos;
        int backups;
        boolean waitingForBackup;
        boolean lastBackupSucceeded;
        boolean expired;
    }

    /**
     * Deletes oldest zip/7z/folder snapshots in {@code worldBackupDir} if more
     * than {@code maxStored} remain. {@code maxStored} < 1 disables trimming.
     * Skips git worktrees. Prefer calling after cloud sync when Drive is enabled.
     */
    public static void trimOldBackupsAfterNewSuccess(
            Path worldBackupDir,
            int maxStored,
            BackupRuntimeContext context) {
        if (maxStored < 1 || worldBackupDir == null || !Files.isDirectory(worldBackupDir)) {
            return;
        }
        if (Files.isDirectory(worldBackupDir.resolve(".git"))) {
            return;
        }
        try {
            List<Path> backups = new ArrayList<>();
            String worldName = worldBackupDir.getFileName().toString();
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(worldBackupDir)) {
                for (Path p : ds) {
                    String name = p.getFileName().toString();
                    // Only Chronos-named artifacts. Never delete unrelated user files.
                    if (!ChronosBackupArtifacts.isChronosBackupName(name, worldName)) {
                        continue;
                    }
                    if (Files.isRegularFile(p) && ChronosBackupArtifacts.isArchiveFileName(name)) {
                        backups.add(p);
                    } else if (Files.isDirectory(p)) {
                        backups.add(p);
                    }
                }
            }
            if (backups.size() <= maxStored) {
                return;
            }
            backups.sort(Comparator.comparingLong((Path p) -> ChronosBackupArtifacts
                    .timestampSortKey(p.getFileName().toString())).reversed());
            for (int i = maxStored; i < backups.size(); i++) {
                Path victim = backups.get(i);
                try {
                    if (Files.isDirectory(victim)) {
                        deleteDirectory(victim);
                    } else {
                        Files.deleteIfExists(victim);
                    }
                } catch (IOException ex) {
                    if (context != null) {
                        context.logError(
                                "Chronos backups: could not delete old backup "
                                        + victim
                                        + ": "
                                        + ex.getMessage());
                    } else {
                        ChronosLogger.error(
                                "Chronos backups: could not delete old backup "
                                        + victim
                                        + ": "
                                        + ex.getMessage());
                    }
                }
            }
        } catch (IOException e) {
            String msg = "Chronos backups: could not trim old backups in "
                    + worldBackupDir
                    + ": "
                    + e.getMessage();
            if (context != null)
                context.logError(msg);
            else
                ChronosLogger.error(msg);
        }
    }

    private static String formatBackupDurationNanos(long startNanos) {
        return formatElapsedNanos(System.nanoTime() - startNanos);
    }

    private static String formatBackupDuration(InFlightBackup run) {
        long end = run.durationEndNanos != 0L ? run.durationEndNanos : System.nanoTime();
        return formatElapsedNanos(end - run.backupStartNanos);
    }

    private static String formatElapsedNanos(long elapsedNanos) {
        if (elapsedNanos < 0L)
            elapsedNanos = 0L;

        double seconds = elapsedNanos / 1_000_000_000.0;
        if (seconds < 60) {
            return String.format(Locale.ROOT, "%.2f s", seconds);
        }
        long mins = (long) (seconds / 60);
        double remainderSeconds = seconds - mins * 60;
        return String.format(Locale.ROOT, "%d min %.1f s", mins, remainderSeconds);
    }

    /**
     * Calculates the total size of all files in the given directory.
     * 
     * @param root The directory to calculate the size of
     * @return The total size of all files in the directory
     */
    private static long directorySizeBytes(Path root) throws IOException {
        if (root == null || !Files.exists(root))
            return 0L;
        final long[] total = new long[1];
        Files.walkFileTree(
                root,
                new SimpleFileVisitor<Path>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                        total[0] += attrs.size();
                        return FileVisitResult.CONTINUE;
                    }
                });
        return total[0];
    }

    private static String formatByteSize(long bytes) {
        if (bytes < 0L)
            bytes = 0L;
        double value = bytes;
        String[] prefixes = { "", "K", "M", "G", "T" };
        int unit = 0;
        while (value >= 1024.0 && unit < prefixes.length - 1) {
            value /= 1024.0;
            unit++;
        }
        String format = unit == 0 || value >= 100.0 ? "%.0f %sB" : "%.1f %sB";
        return String.format(Locale.ROOT, format, value, prefixes[unit]);
    }

    /**
     * {@link Path#relativize} throws {@link IllegalArgumentException} when roots
     * differ (common on Windows if the walk paths are not normalized the same way
     * as the world root). Fall back to URI relativization used by other backup
     * mods.
     */
    private static Path relativizeToWorldRoot(Path worldRoot, Path fullPath) throws IOException {
        Path root = worldRoot.toAbsolutePath().normalize();
        Path full = fullPath.toAbsolutePath().normalize();
        if (!full.startsWith(root)) {
            throw new IOException("Path is not under world root (cannot copy): root=" + root + " path=" + full);
        }
        try {
            return root.relativize(full);
        } catch (IllegalArgumentException e) {
            URI relativeUri = root.toUri().relativize(full.toUri());
            if (relativeUri.isAbsolute()) {
                throw new IOException("Cannot relativize path under world root: root=" + root + " path=" + full, e);
            }
            return Paths.get(relativeUri);
        }
    }

    private static void copySaveContainersToSnapshot(
            Path layoutRoot,
            List<Path> saveContainers,
            Path snapshotRoot,
            List<String> copyBlacklist,
            int maxCopyWorkerThreads,
            int[] outCopied)
            throws IOException {
        List<Path> sources = saveContainersToCopy(layoutRoot, saveContainers);
        int totalCopied = 0;
        for (Path sourceRoot : sources) {
            Path dest = SaveRootDiscovery.snapshotPathForSourceRoot(layoutRoot, sourceRoot, snapshotRoot);
            Files.createDirectories(dest);
            int[] part = new int[1];
            RustPrunerBridge.copyWorldToCache(
                    sourceRoot, dest, copyBlacklist, maxCopyWorkerThreads, part);
            totalCopied += part[0];
        }
        outCopied[0] = totalCopied;
    }

    private static List<Path> saveContainersToCopy(Path layoutRoot, List<Path> saveContainers) {
        if (saveContainers == null || saveContainers.isEmpty()) {
            return Collections.singletonList(layoutRoot);
        }
        if (saveContainers.size() == 1) {
            return Collections.singletonList(saveContainers.get(0));
        }
        return saveContainers;
    }

    private static void assertCacheOutsideSaveContainers(
            List<Path> saveContainers,
            Path layoutRoot,
            Path cacheSnapshotPath)
            throws IOException {
        Path cache = cacheSnapshotPath.toAbsolutePath().normalize();
        for (Path sourceRoot : saveContainersToCopy(layoutRoot, saveContainers)) {
            Path source = sourceRoot.toAbsolutePath().normalize();
            if (cache.startsWith(source)) {
                throw new IOException(
                        "Refusing backup: chronos cache folder would live inside the world directory "
                                + "(game/run directory resolution is wrong for this setup). world="
                                + source
                                + " cache="
                                + cache);
            }
        }
    }

    private static void writeArchiveSnapshot(
            Path snapshotPath,
            Path archiveOutputPath,
            boolean sevenZ,
            int pruneSeconds,
            int pruneThreads)
            throws IOException {
        Files.deleteIfExists(archiveOutputPath);
        // Native pack applies the shared store-blacklist (MCA/SST/etc). pruneSeconds=0
        // skips pruning.
        if (sevenZ) {
            RustPrunerBridge.pruneWorldToSevenZ(
                    snapshotPath, archiveOutputPath, pruneSeconds, pruneThreads);
        } else {
            RustPrunerBridge.pruneWorldToZip(
                    snapshotPath, archiveOutputPath, pruneSeconds, pruneThreads);
        }
    }

    private static void deleteDirectory(Path path) throws IOException {
        if (path == null || !Files.exists(path))
            return;

        IOException last = null;
        for (int attempt = 0; attempt < 6; attempt++) {
            try {
                deleteDirectoryOnce(path);
                return;
            } catch (IOException e) {
                last = e;
                try {
                    Thread.sleep(40L * (attempt + 1));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
        throw last;
    }

    private static void deleteDirectoryOnce(Path path) throws IOException {
        Files.walkFileTree(
                path,
                new SimpleFileVisitor<Path>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                        clearReadonlyQuietly(file);
                        Files.deleteIfExists(file);
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                        if (exc != null)
                            throw exc;
                        clearReadonlyQuietly(dir);
                        Files.deleteIfExists(dir);
                        return FileVisitResult.CONTINUE;
                    }
                });
    }

    private static void clearReadonlyQuietly(Path path) {
        try {
            Files.setAttribute(
                    path, "dos:readonly", Boolean.FALSE, java.nio.file.LinkOption.NOFOLLOW_LINKS);
        } catch (IOException | UnsupportedOperationException ignored) {
            // Non-Windows or unsupported.
        }
    }

    public static void ShutdownBackupper() {
        shutdownRequested = true;

        // Restore autosave immediately. Finalize's deferred restore will never run
        // once the server tick loop is gone, and vanilla stop skips noSave worlds.
        PendingBackupBegin pending = pendingBackupBegin;
        pendingBackupBegin = null;
        if (pending != null && pending.savesPaused) {
            BackupWorldController wc = pending.context.getWorldController();
            if (wc != null) {
                wc.setWorldSavingDisabled(pending.context.getServerHandle(), false);
            }
        }

        InFlightBackup run = inFlightBackup;
        if (run != null) {
            if (run.attemptedSavingPause
                    && run.worldController != null
                    && !run.savesRestoredOnMainThread) {
                run.worldController.setWorldSavingDisabled(run.serverHandle, false);
                run.savesRestoredOnMainThread = true;
                run.attemptedSavingPause = false;
            }
            Thread worker = run.workerThread;
            if (worker != null) {
                worker.interrupt();
            }
        }

        PendingAutosaveRestore pendingRestore = pendingAutosaveRestore;
        pendingAutosaveRestore = null;
        if (pendingRestore != null) {
            pendingRestore.worldController.setWorldSavingDisabled(pendingRestore.serverHandle, false);
        }

        // Stop scheduled backup checks and cancel queued run-now tasks
        Scheduler.ShutdownScheduler();

        // Delete temporary folders
        try {
            deleteDirectory(cacheFolder);
        } catch (IOException e) {
            ChronosLogger.error("Failed to delete cache folder: " + e.getMessage());
        }
        cleanupSpeedtestFolder(null);
    }
}

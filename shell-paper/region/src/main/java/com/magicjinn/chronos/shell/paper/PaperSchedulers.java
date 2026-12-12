package com.magicjinn.chronos.shell.paper;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import java.util.concurrent.CountDownLatch;

/**
 * Routes tasks through Paper/Folia region schedulers when the runtime exposes
 * them, else BukkitScheduler. Compiled only into region-capable plugin jars
 * (direct paper-api calls, no {@code Method.invoke}).
 */
final class PaperSchedulers {
    private static final boolean USE_REGION_SCHEDULERS = probeRegionSchedulers();

    private static boolean probeRegionSchedulers() {
        try {
            Bukkit.getServer().getGlobalRegionScheduler();
            Bukkit.getServer().getRegionScheduler();
            return true;
        } catch (NoSuchMethodError | NoClassDefFoundError ignored) {
            // Spigot/Bukkit or pre-region Paper.
            return false;
        }
    }

    static boolean usesRegionSchedulers() {
        return USE_REGION_SCHEDULERS;
    }

    /** Blocks until {@code task} has run on the global region thread. */
    static void runGlobalSync(Plugin plugin, Runnable task) {
        if (runsOnGlobalThread()) {
            task.run();
            return;
        }
        awaitCompletion(plugin, task);
    }

    /**
     * Blocks until {@code task} has run on the region thread that owns
     * {@code world}'s spawn chunk. Must not be called from Folia's global tick
     * thread.
     */
    static void runOnWorldSync(Plugin plugin, World world, Runnable task) {
        if (!USE_REGION_SCHEDULERS) {
            runOnPrimaryThread(plugin, task);
            return;
        }
        if (runsOnGlobalThread()) {
            throw new IllegalStateException("Cannot block the global tick thread waiting for region work.");
        }
        if (isOwnedByCurrentRegion(world)) {
            task.run();
            return;
        }
        int chunkX = world.getSpawnLocation().getBlockX() >> 4;
        int chunkZ = world.getSpawnLocation().getBlockZ() >> 4;
        awaitRegionCompletion(plugin, world, chunkX, chunkZ, task);
    }

    /**
     * Schedules {@code task} on the region thread that owns {@code world}'s spawn
     * chunk.
     */
    static void runOnWorldAsync(Plugin plugin, World world, Runnable task) {
        if (!USE_REGION_SCHEDULERS) {
            runOnPrimaryThread(plugin, task);
            return;
        }
        if (isOwnedByCurrentRegion(world)) {
            task.run();
            return;
        }
        int chunkX = world.getSpawnLocation().getBlockX() >> 4;
        int chunkZ = world.getSpawnLocation().getBlockZ() >> 4;
        scheduleRegion(plugin, world, chunkX, chunkZ, task);
    }

    private static void awaitRegionCompletion(
            Plugin plugin, World world, int chunkX, int chunkZ, Runnable task) {
        CountDownLatch latch = new CountDownLatch(1);
        Runnable wrapped = () -> {
            try {
                task.run();
            } finally {
                latch.countDown();
            }
        };
        scheduleRegion(plugin, world, chunkX, chunkZ, wrapped);
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Failed to schedule synchronous region task.", e);
        }
    }

    static void runGlobal(Plugin plugin, Runnable task) {
        if (USE_REGION_SCHEDULERS) {
            Bukkit.getServer()
                    .getGlobalRegionScheduler()
                    .run(plugin, ignored -> task.run());
            return;
        }
        if (Bukkit.isPrimaryThread()) {
            task.run();
        } else {
            Bukkit.getScheduler().runTask(plugin, task);
        }
    }

    static void runGlobalTimer(Plugin plugin, Runnable task, long initialDelay, long period) {
        if (USE_REGION_SCHEDULERS) {
            Bukkit.getServer()
                    .getGlobalRegionScheduler()
                    .runAtFixedRate(plugin, ignored -> task.run(), initialDelay, period);
            return;
        }
        Bukkit.getScheduler().runTaskTimer(plugin, task, initialDelay, period);
    }

    static boolean runsOnGlobalThread() {
        // Folia maps this to the global region tick thread. Paper keeps the primary
        // thread.
        return Bukkit.isPrimaryThread();
    }

    private static boolean isOwnedByCurrentRegion(World world) {
        try {
            int chunkX = world.getSpawnLocation().getBlockX() >> 4;
            int chunkZ = world.getSpawnLocation().getBlockZ() >> 4;
            return Bukkit.isOwnedByCurrentRegion(world, chunkX, chunkZ);
        } catch (NoSuchMethodError ignored) {
            return false;
        }
    }

    private static void scheduleRegion(
            Plugin plugin, World world, int chunkX, int chunkZ, Runnable task) {
        io.papermc.paper.threadedregions.scheduler.RegionScheduler scheduler = Bukkit.getServer().getRegionScheduler();
        try {
            scheduler.execute(plugin, world, chunkX, chunkZ, task);
        } catch (NoSuchMethodError ignored) {
            // Older Folia builds only expose run(Consumer).
            scheduler.run(plugin, world, chunkX, chunkZ, ignoredTask -> task.run());
        }
    }

    private static void runOnPrimaryThread(Plugin plugin, Runnable task) {
        if (Bukkit.isPrimaryThread()) {
            task.run();
            return;
        }
        CountDownLatch latch = new CountDownLatch(1);
        Bukkit.getScheduler().runTask(plugin, () -> {
            try {
                task.run();
            } finally {
                latch.countDown();
            }
        });
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Failed to schedule synchronous primary-thread task.", e);
        }
    }

    private static void awaitCompletion(Plugin plugin, Runnable task) {
        CountDownLatch latch = new CountDownLatch(1);
        Runnable wrapped = () -> {
            try {
                task.run();
            } finally {
                latch.countDown();
            }
        };
        Bukkit.getServer()
                .getGlobalRegionScheduler()
                .run(plugin, ignored -> wrapped.run());
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Failed to schedule synchronous global region task.", e);
        }
    }
}

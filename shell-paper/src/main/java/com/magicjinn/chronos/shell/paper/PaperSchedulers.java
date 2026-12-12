package com.magicjinn.chronos.shell.paper;

import java.util.concurrent.CountDownLatch;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;

/**
 * BukkitScheduler path for Paper/Spigot/Bukkit jars compiled without region
 * scheduler APIs. Region-capable compile groups replace this class with
 * {@code shell-paper/region}'s implementation.
 */
final class PaperSchedulers {
    static boolean usesRegionSchedulers() {
        return false;
    }

    static void runGlobalSync(Plugin plugin, Runnable task) {
        runOnPrimaryThread(plugin, task);
    }

    static void runOnWorldSync(Plugin plugin, World world, Runnable task) {
        runOnPrimaryThread(plugin, task);
    }

    static void runOnWorldAsync(Plugin plugin, World world, Runnable task) {
        runOnPrimaryThread(plugin, task);
    }

    static void runGlobal(Plugin plugin, Runnable task) {
        if (Bukkit.isPrimaryThread()) {
            task.run();
        } else {
            Bukkit.getScheduler().runTask(plugin, task);
        }
    }

    static void runGlobalTimer(Plugin plugin, Runnable task, long initialDelay, long period) {
        Bukkit.getScheduler().runTaskTimer(plugin, task, initialDelay, period);
    }

    static boolean runsOnGlobalThread() {
        return Bukkit.isPrimaryThread();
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
}

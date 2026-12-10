package com.magicjinn.chronos.shell.forge;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Waits for {@link net.minecraft.world.storage.ThreadedFileIOBase} to finish
 * queued chunk writes after {@code saveAllChunks} / {@code saveAllWorlds}.
 * Those saves enqueue work on Minecraft's async IO thread; copying the world
 * before that queue drains can miss very recent block changes.
 */
public final class LegacyForgeThreadedIoFlush {
    private static final LegacyForgeThreadedIoFlush INSTANCE = new LegacyForgeThreadedIoFlush();

    private volatile Phase phase = Phase.IDLE;
    private volatile Thread ioWaitThread;
    private volatile boolean ioWaitDone;
    private volatile boolean ioWaitInterrupted;

    private enum Phase {
        IDLE,
        WAITING_IO
    }

    public static LegacyForgeThreadedIoFlush get() {
        return INSTANCE;
    }

  /**
   * Runs {@code saveTask} once, then waits (off the server thread) for threaded
   * chunk IO to finish. Returns {@code false} until the IO queue is drained.
   */
    public boolean advance(Runnable saveTask) {
        if (Boolean.getBoolean("chronos.skipThreadedIoWait")) {
            saveTask.run();
            return true;
        }
        if (phase == Phase.WAITING_IO) {
            if (!ioWaitDone) {
                return false;
            }
            reset();
            return true;
        }
        saveTask.run();
        startIoWait();
        return false;
    }

    /** Interrupts an in-flight IO wait after backup begin was cancelled. */
    public void abandon() {
        Thread waiter = ioWaitThread;
        if (waiter != null && waiter.isAlive()) {
            waiter.interrupt();
            ioWaitInterrupted = true;
        }
        reset();
    }

    private void startIoWait() {
        phase = Phase.WAITING_IO;
        ioWaitDone = false;
        ioWaitInterrupted = false;
        ioWaitThread = new Thread(this::runIoWait, "Chronos-LegacyThreadedIO-Wait");
        ioWaitThread.setDaemon(true);
        ioWaitThread.start();
    }

    private void runIoWait() {
        try {
            waitForChunkIo();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            ioWaitInterrupted = true;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to wait for legacy threaded chunk IO", e);
        } finally {
            ioWaitDone = true;
        }
    }

    private void reset() {
        phase = Phase.IDLE;
        ioWaitThread = null;
        ioWaitDone = false;
        ioWaitInterrupted = false;
    }

    private static void waitForChunkIo() throws ReflectiveOperationException, InterruptedException {
        Class<?> ioClass = Class.forName("net.minecraft.world.storage.ThreadedFileIOBase");
        Object instance = null;
        try {
            Method getInstance = ioClass.getMethod("getThreadedIOInstance");
            instance = getInstance.invoke(null);
        } catch (NoSuchMethodException ignored) {
            Field field = ioClass.getField("threadedIOInstance");
            instance = field.get(null);
        }
        Method waitForFinish = ioClass.getMethod("waitForFinish");
        waitForFinish.invoke(instance);
    }
}
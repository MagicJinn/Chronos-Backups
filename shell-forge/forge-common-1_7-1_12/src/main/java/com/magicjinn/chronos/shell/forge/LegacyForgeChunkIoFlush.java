package com.magicjinn.chronos.shell.forge;

import net.minecraft.world.WorldServer;

/**
 * On Forge 1.7.10–1.12, {@code saveAllChunks} / {@code saveAllWorlds} only
 * enqueue Anvil chunk writes on {@code ThreadedFileIOBase}. Calling
 * {@link WorldServer#flush()} drains that queue and closes region handles
 * ({@code RegionFileCache}), so a filesystem backup cannot race ahead of the
 * IO thread.
 */
public final class LegacyForgeChunkIoFlush {
    private LegacyForgeChunkIoFlush() {}

    public static void drainQueuedChunkWrites(WorldServer[] worlds) {
        if (worlds == null) {
            return;
        }
        for (WorldServer world : worlds) {
            if (world != null) {
                // WorldServerMulti.flush is often a no-op for shared save handlers;
                // the overworld WorldServer.flush performs the real wait.
                world.flush();
            }
        }
    }
}

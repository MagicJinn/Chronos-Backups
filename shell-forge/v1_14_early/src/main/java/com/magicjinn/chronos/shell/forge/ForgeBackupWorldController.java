package com.magicjinn.chronos.shell.forge;

import com.magicjinn.chronos.core.BackupWorldController;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.ServerWorld;

/**
 * Forge 1.14.2-1.14.3 MCP. Flush players + chunks via
 * {@link MinecraftServer#save}, then toggle
 * {@link ServerWorld#disableLevelSaving} while copying.
 */
public final class ForgeBackupWorldController implements BackupWorldController {

    @Override
    public void saveAllWorldData(Object serverHandle) {
        if (!(serverHandle instanceof MinecraftServer)) {
            return;
        }
        MinecraftServer server = (MinecraftServer) serverHandle;
        server.getPlayerList().saveAllPlayerData();
        // suppressLogs, flush, force
        server.save(true, true, true);
    }

    @Override
    public boolean setWorldSavingDisabled(Object serverHandle, boolean disabled) {
        if (!(serverHandle instanceof MinecraftServer))
            return false;

        MinecraftServer server = (MinecraftServer) serverHandle;
        boolean touched = false;
        for (ServerWorld world : server.getWorlds()) {
            if (world == null)
                continue;

            world.disableLevelSaving = disabled;
            touched = true;
        }
        return touched;
    }
}

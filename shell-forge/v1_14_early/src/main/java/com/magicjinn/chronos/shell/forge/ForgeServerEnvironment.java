package com.magicjinn.chronos.shell.forge;

import com.magicjinn.chronos.core.ServerEnvironment;
import com.magicjinn.chronos.shell.ChronosConstants;
import java.io.File;
import java.nio.file.Path;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.ServerWorld;
import net.minecraft.world.dimension.DimensionType;

/** Forge 1.14.2-1.14.3 MCP server paths. */
public final class ForgeServerEnvironment implements ServerEnvironment {
    private final MinecraftServer server;

    public ForgeServerEnvironment(MinecraftServer server) {
        this.server = server;
    }

    @Override
    public boolean isDedicatedServer() {
        return server.isDedicatedServer();
    }

    @Override
    public String getWorldName() {
        String folder = server.getFolderName();
        if (folder != null && !folder.trim().isEmpty()) {
            return folder.trim();
        }
        String named = server.getWorldName();
        if (named != null && !named.trim().isEmpty()) {
            return named.trim();
        }
        return ChronosConstants.DEFAULT_WORLD_NAME;
    }

    @Override
    public Path getRunDirectory() {
        return server.getDataDirectory().toPath().toAbsolutePath().normalize();
    }

    @Override
    public Path getWorldSaveRoot() {
        if (server.isDedicatedServer()) {
            return getRunDirectory().resolve(getWorldName()).normalize();
        }
        ServerWorld overworld = server.getWorld(DimensionType.OVERWORLD);
        if (overworld != null) {
            File dir = overworld.getSaveHandler().getWorldDirectory();
            if (dir != null)
                return dir.toPath().toAbsolutePath().normalize();
        }
        return getRunDirectory().resolve("saves").resolve(getWorldName()).normalize();
    }
}

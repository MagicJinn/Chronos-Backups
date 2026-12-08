package com.magicjinn.chronos.shell.mojmap.common;

import com.magicjinn.chronos.core.ShellMessenger;
import java.util.function.Supplier;
import net.minecraft.server.MinecraftServer;

/**
 * Minecraft 26.4+ command dispatch ({@code Commands#getDispatcher()} removed).
 * Chronos only invokes this from the server tick drain.
 */
public final class MojmapShellMessenger implements ShellMessenger {
    private final Supplier<MinecraftServer> server;

    public MojmapShellMessenger(Supplier<MinecraftServer> server) {
        this.server = server;
    }

    @Override
    public void sendChat(String command) {
        MinecraftServer mcServer = server.get();
        if (mcServer == null || command == null || command.trim().isEmpty())
            return;

        mcServer.getCommands().performPrefixedCommand(
                mcServer.createCommandSourceStack(),
                command);
    }
}
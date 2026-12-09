package com.magicjinn.chronos.shell.paper;

import com.magicjinn.chronos.core.config.Config;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.entity.Player;

final class PaperCommandGate {
    private PaperCommandGate() {}

    static boolean mayExecute(CommandSender sender) {
        int required = Config.getCommandRequiredPermissionLevel();
        if (required <= 0) {
            return true;
        }
        // Match Brigadier level-4 default: ops + console only. Command blocks
        // are level 2 and must not run backup/export/reload.
        if (sender instanceof Player) {
            return sender.isOp();
        }
        return sender instanceof ConsoleCommandSender
                || sender instanceof RemoteConsoleCommandSender;
    }
}

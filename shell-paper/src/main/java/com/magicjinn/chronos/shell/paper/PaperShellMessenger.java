package com.magicjinn.chronos.shell.paper;

import com.magicjinn.chronos.core.ShellMessenger;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

/**
 * Paper/Bukkit chat dispatch. Prefer the global tick (Folia) / primary thread.
 * Command handlers may flush from a region thread, so hop when needed.
 */
final class PaperShellMessenger implements ShellMessenger {
    @Override
    public void sendChat(String command) {
        if (command == null || command.trim().isEmpty())
            return;

        final String line = command.charAt(0) == '/' ? command.substring(1) : command;

        Runnable dispatch = () -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), line);
        if (PaperSchedulers.usesRegionSchedulers() && !PaperSchedulers.runsOnGlobalThread()) {
            Plugin plugin = PaperRuntime.plugin(Bukkit.getServer());
            PaperSchedulers.runGlobal(plugin, dispatch);
            return;
        }
        dispatch.run();
    }
}

package com.magicjinn.chronos.shell;

import java.util.function.Predicate;

import com.magicjinn.chronos.core.config.Config;
import com.mojang.brigadier.arguments.ArgumentType;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.server.permissions.PermissionCheck;

/**
 * Minecraft 26.4+ serializable Brigadier pieces. Loaded reflectively from
 * {@link ChronosBrigadier} so older MC versions keep using raw Brigadier types,
 * and Fabric remapping rewrites these Minecraft references in this class's
 * bytecode (string-based {@code Class.forName} of Minecraft classes would not).
 */
public final class ChronosMcSerializableArgs {
    public static ArgumentType<Integer> integer() {
        return IntegerArgument.integer();
    }

    public static ArgumentType<String> word() {
        return StringArgument.word();
    }

    /**
     * SuggestionBox only accepts {@code PermissionProviderCheck} predicates.
     * Level is read once at command registration from
     * {@code commandRequiredPermissionLevel}.
     */
    public static Predicate<?> chronosRequires() {
        int req = Math.min(4, Math.max(0, Config.getCommandRequiredPermissionLevel()));
        PermissionCheck check;
        switch (req) {
            case 0:
                check = CommandPermissionLevels.LEVEL_ALL;
                break;
            case 1:
                check = CommandPermissionLevels.LEVEL_MODERATORS;
                break;
            case 2:
                check = CommandPermissionLevels.LEVEL_GAMEMASTERS;
                break;
            case 3:
                check = CommandPermissionLevels.LEVEL_ADMINS;
                break;
            default:
                check = CommandPermissionLevels.LEVEL_OWNERS;
                break;
        }
        return Commands.hasPermission(check);
    }
}

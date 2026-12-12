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
 * Minecraft 26.4+ serializable Brigadier pieces. Installed into
 * {@link ChronosBrigadier} when this class loads (26.x jars include
 * {@code shell-mojmap/v26_4}). Older 26.x runtimes missing
 * {@code IntegerArgument} / {@code StringArgument} leave Brigadier on raw
 * types via {@link NoClassDefFoundError}. Fabric remapping rewrites these
 * Minecraft references in this class's bytecode.
 */
public final class ChronosMcSerializableArgs {
    static {
        installIfAvailable();
    }

    /**
     * Probes 26.4+ argument classes and installs them into
     * {@link ChronosBrigadier} when linkage succeeds.
     */
    public static void installIfAvailable() {
        try {
            ChronosBrigadier.McSerializableArgs bridge = new ChronosBrigadier.McSerializableArgs() {
                @Override
                public ArgumentType<Integer> integer() {
                    return IntegerArgument.integer();
                }

                @Override
                public ArgumentType<String> word() {
                    return StringArgument.word();
                }

                @Override
                public Predicate<?> chronosRequires() {
                    return ChronosMcSerializableArgs.chronosRequires();
                }
            };
            // Force-link IntegerArgument / StringArgument / permission types now.
            bridge.integer();
            bridge.word();
            bridge.chronosRequires();
            ChronosBrigadier.installMcSerializableArgs(bridge);
        } catch (NoClassDefFoundError | ExceptionInInitializerError ignored) {
            // 26.1-26.3, helper ships, serializable MC arg classes do not.
        }
    }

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

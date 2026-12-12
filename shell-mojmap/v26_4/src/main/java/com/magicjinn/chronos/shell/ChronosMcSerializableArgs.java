package com.magicjinn.chronos.shell;

import java.util.function.Predicate;

import com.magicjinn.chronos.core.config.Config;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.serialization.MapCodec;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.PermissionSet;

/**
 * Minecraft 26.4+ serializable Brigadier pieces. Installed into
 * {@link ChronosBrigadier} when this class loads (26.x jars include
 * {@code shell-mojmap/v26_4}). Older 26.x runtimes missing
 * {@code IntegerArgument} / {@code StringArgument} leave Brigadier on raw
 * types via {@link NoClassDefFoundError}. Fabric remapping rewrites these
 * Minecraft references in this class's bytecode.
 */
public final class ChronosMcSerializableArgs {
    private static volatile Predicate<?> chronosRequires;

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
     * The check re-reads {@code commandRequiredPermissionLevel} on each
     * evaluation so {@code /chronos reload} / autoReload take effect without
     * re-registering the command tree.
     */
    public static Predicate<?> chronosRequires() {
        Predicate<?> cached = chronosRequires;
        if (cached != null)
            return cached;

        // Live PermissionCheck. Delegates to the configured level check.
        // codec() is only used by rare command-tree JSON dumps.
        PermissionCheck dynamic = new PermissionCheck() {
            @Override
            public boolean check(PermissionSet source) {
                return requiredLevelCheck().check(source);
            }

            @Override
            public MapCodec<? extends PermissionCheck> codec() {
                return requiredLevelCheck().codec();
            }
        };
        Predicate<?> created = Commands.hasPermission(dynamic);
        chronosRequires = created;
        return created;
    }

    private static PermissionCheck requiredLevelCheck() {
        int req = Math.min(4, Math.max(0, Config.getCommandRequiredPermissionLevel()));
        switch (req) {
            case 0:
                return CommandPermissionLevels.LEVEL_ALL;
            case 1:
                return CommandPermissionLevels.LEVEL_MODERATORS;
            case 2:
                return CommandPermissionLevels.LEVEL_GAMEMASTERS;
            case 3:
                return CommandPermissionLevels.LEVEL_ADMINS;
            default:
                return CommandPermissionLevels.LEVEL_OWNERS;
        }
    }
}

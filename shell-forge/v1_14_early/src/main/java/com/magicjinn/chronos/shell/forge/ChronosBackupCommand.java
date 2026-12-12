package com.magicjinn.chronos.shell.forge;

import com.magicjinn.chronos.core.ChronosLogger;
import com.magicjinn.chronos.core.Scheduler.EnqueueResult;
import com.magicjinn.chronos.core.config.Config;
import com.magicjinn.chronos.shell.ChronosBrigadier;
import com.magicjinn.chronos.shell.ChronosCommandActions;
import com.magicjinn.chronos.shell.ChronosCommandLiterals;
import com.magicjinn.chronos.shell.ChronosConstants;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.command.CommandSource;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.text.StringTextComponent;

/**
 * Forge 1.14.2-1.14.3 MCP commands. Queues long-running work onto the server
 * thread when RCON/Brigadier is off-thread (same pattern as the Mojmap 1.14
 * registrar).
 */
final class ChronosBackupCommand {
    static void register(CommandDispatcher<CommandSource> dispatcher) {
        ChronosBrigadier.Hooks<CommandSource> hooks = new ChronosBrigadier.Hooks<CommandSource>() {
            @Override
            public void feedback(CommandSource source, String message, boolean broadcastToOps) {
                source.sendFeedback(new StringTextComponent(message), broadcastToOps);
            }

            @Override
            public boolean mayExecuteChronos(CommandSource source) {
                return source.hasPermissionLevel(Config.getCommandRequiredPermissionLevel());
            }

            @Override
            public int backupReturnCode(boolean started) {
                return 1;
            }

            @Override
            public int cancelReturnCode(boolean cancelled) {
                return 1;
            }
        };
        dispatcher.register(buildRoot(hooks));
    }

    private static LiteralArgumentBuilder<CommandSource> buildRoot(
            ChronosBrigadier.Hooks<CommandSource> hooks) {
        return LiteralArgumentBuilder.<CommandSource>literal(ChronosCommandLiterals.ROOT)
                .requires(hooks::mayExecuteChronos)
                .executes(ctx -> onServerThread(ctx, c -> {
                    hooks.feedback(c.getSource(), ChronosCommandActions.messageChronosUsage(), false);
                    return hooks.backupReturnCode(false);
                }))
                .then(LiteralArgumentBuilder.<CommandSource>literal(ChronosCommandLiterals.BACKUP)
                        .executes(ctx -> onServerThread(ctx, c -> {
                            EnqueueResult start = ChronosCommandActions.tryStartManualBackup();
                            if (start == EnqueueResult.ALREADY_RUNNING) {
                                hooks.feedback(
                                        c.getSource(),
                                        ChronosCommandActions.messageManualBackupAlreadyRunning(),
                                        false);
                            } else if (start == EnqueueResult.NO_RUNTIME) {
                                hooks.feedback(
                                        c.getSource(),
                                        ChronosCommandActions.messageRuntimeInactive(),
                                        false);
                            }
                            return hooks.backupReturnCode(start == EnqueueResult.QUEUED);
                        })))
                .then(LiteralArgumentBuilder.<CommandSource>literal(ChronosCommandLiterals.CANCEL)
                        .executes(ctx -> onServerThread(ctx, c -> {
                            boolean cancelled = ChronosCommandActions.requestCancelInFlightBackup();
                            if (!cancelled) {
                                hooks.feedback(
                                        c.getSource(),
                                        ChronosCommandActions.messageCancelNothingRunning(),
                                        false);
                            }
                            return hooks.cancelReturnCode(cancelled);
                        })))
                .then(LiteralArgumentBuilder.<CommandSource>literal(ChronosCommandLiterals.SPEEDTEST)
                        .then(RequiredArgumentBuilder.<CommandSource, Integer>argument(
                                "s", IntegerArgumentType.integer())
                                .executes(ctx -> onServerThread(ctx, c -> {
                                    int s = IntegerArgumentType.getInteger(c, "s");
                                    EnqueueResult start = ChronosCommandActions.tryStartSpeedtest(s);
                                    if (start == EnqueueResult.ALREADY_RUNNING) {
                                        hooks.feedback(
                                                c.getSource(),
                                                ChronosCommandActions.messageSpeedtestAlreadyRunning(),
                                                false);
                                    } else if (start == EnqueueResult.NO_RUNTIME) {
                                        hooks.feedback(
                                                c.getSource(),
                                                ChronosCommandActions.messageRuntimeInactive(),
                                                false);
                                    }
                                    return hooks.backupReturnCode(start == EnqueueResult.QUEUED);
                                }))))
                .then(LiteralArgumentBuilder.<CommandSource>literal(ChronosCommandLiterals.LIST)
                        .executes(ctx -> onServerThread(ctx, c -> {
                            hooks.feedback(
                                    c.getSource(),
                                    ChronosCommandActions.tryListBackups(),
                                    false);
                            return hooks.successReturnCode();
                        })))
                .then(LiteralArgumentBuilder.<CommandSource>literal(ChronosCommandLiterals.EXPORT)
                        .then(RequiredArgumentBuilder.<CommandSource, String>argument(
                                "tag", StringArgumentType.word())
                                .suggests((ctx, builder) -> ChronosBrigadier.suggestExportTags(builder))
                                .executes(ctx -> onServerThread(ctx, c -> {
                                    String tag = StringArgumentType.getString(c, "tag");
                                    hooks.feedback(
                                            c.getSource(),
                                            ChronosCommandActions.tryExportGitBackup(tag),
                                            false);
                                    return hooks.successReturnCode();
                                }))))
                .then(LiteralArgumentBuilder.<CommandSource>literal(ChronosCommandLiterals.RELOAD)
                        .executes(ctx -> onServerThread(ctx, c -> {
                            boolean applied = ChronosCommandActions.tryReloadConfig();
                            hooks.feedback(
                                    c.getSource(),
                                    applied
                                            ? ChronosCommandActions.messageReloadApplied()
                                            : ChronosCommandActions.messageReloadFailed(),
                                    false);
                            return hooks.successReturnCode();
                        })));
    }

    @FunctionalInterface
    private interface ServerCommandAction {
        int run(CommandContext<CommandSource> ctx) throws CommandSyntaxException;
    }

    private static int onServerThread(CommandContext<CommandSource> ctx, ServerCommandAction action)
            throws CommandSyntaxException {
        if (ChronosConstants.isMinecraftServerThread())
            return action.run(ctx);
        
        MinecraftServer server = ctx.getSource().getServer();
        server.execute(
                () -> {
                    try {
                        action.run(ctx);
                    } catch (CommandSyntaxException e) {
                        ChronosLogger.error("Chronos command failed on server thread: " + e.getMessage());
                    } catch (RuntimeException e) {
                        ChronosLogger.error("Chronos command failed on server thread", e);
                    }
                });
        return Command.SINGLE_SUCCESS;
    }
}

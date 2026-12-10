package com.magicjinn.chronos.shell;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

import com.magicjinn.chronos.core.Scheduler.EnqueueResult;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.StringRange;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;

/**
 * Single Brigadier tree for
 * {@code /chronos backup|cancel|speedtest|list|export|reload}, shared by
 * loaders that ship Brigadier. Uses {@link LiteralArgumentBuilder#literal} so
 * we do not depend on version-specific {@code Commands} classes.
 *
 * <p>
 * Kept in {@code shell-brigadier} (not {@code shell-shared}) so Forge 1.12
 * variants, which do not put Brigadier on the compile classpath, can still
 * compile shared sources.
 */
public final class ChronosBrigadier {
    /**
     * Minecraft 26.4+ replaced raw Brigadier argument types with serializable
     * wrappers. Present only when {@link ChronosMcSerializableArgs} is on the
     * classpath and links (26.4+). Older 26.x jars that still ship the helper
     * fall back to Brigadier if those Minecraft classes are missing.
     */
    private static final boolean USE_MC_SERIALIZABLE_ARGS = mcSerializableArgsAvailable();

    private ChronosBrigadier() {
    }

    /**
     * Loader-specific chat and return-code behavior (Mojang mapped
     * {@code sendSuccess} vs Forge
     * 1.13 {@code sendFeedback}, etc.).
     */
    public interface Hooks<S> {
        void feedback(S source, String message, boolean broadcastToOps);

        int backupReturnCode(boolean started);

        int cancelReturnCode(boolean cancelled);

        /**
         * Whether {@code source} may run Chronos commands (see config
         * {@code commandRequiredPermissionLevel}).
         */
        boolean mayExecuteChronos(S source);

        /** Successful completion of a subcommand that does not map to backup/cancel semantics. */
        default int successReturnCode() {
            return backupReturnCode(true);
        }
    }

    public static <S> LiteralArgumentBuilder<S> buildRoot(Hooks<S> hooks) {
        RequiredArgumentBuilder<S, String> exportTag = RequiredArgumentBuilder.<S, String>argument(
                "tag", wordArgument())
                .executes(ctx -> {
                    String tag = ctx.getArgument("tag", String.class);
                    hooks.feedback(
                            ctx.getSource(),
                            ChronosCommandActions.tryExportGitBackup(tag),
                            false);
                    return hooks.successReturnCode();
                });
        // Raw SuggestionProvider lambdas are also rejected by 26.4 SuggestionBox.
        if (!USE_MC_SERIALIZABLE_ARGS) {
            exportTag.suggests((ctx, builder) -> suggestExportTags(builder));
        }

        return LiteralArgumentBuilder.<S>literal(ChronosCommandLiterals.ROOT)
                .requires(requirementPredicate(hooks))
                .executes(ctx -> {
                    hooks.feedback(
                            ctx.getSource(), ChronosCommandActions.messageChronosUsage(), false);
                    return hooks.backupReturnCode(false);
                })
                .then(LiteralArgumentBuilder.<S>literal(ChronosCommandLiterals.BACKUP)
                        .executes(ctx -> {
                            EnqueueResult start = ChronosCommandActions.tryStartManualBackup();
                            if (start == EnqueueResult.ALREADY_RUNNING) {
                                hooks.feedback(
                                        ctx.getSource(),
                                        ChronosCommandActions.messageManualBackupAlreadyRunning(),
                                        false);
                            } else if (start == EnqueueResult.NO_RUNTIME) {
                                hooks.feedback(
                                        ctx.getSource(),
                                        ChronosCommandActions.messageRuntimeInactive(),
                                        false);
                            }
                            return hooks.backupReturnCode(start == EnqueueResult.QUEUED);
                        }))
                .then(LiteralArgumentBuilder.<S>literal(ChronosCommandLiterals.CANCEL)
                        .executes(ctx -> {
                            boolean cancelled = ChronosCommandActions.requestCancelInFlightBackup();
                            if (!cancelled) {
                                hooks.feedback(
                                        ctx.getSource(),
                                        ChronosCommandActions.messageCancelNothingRunning(),
                                        false);
                            }
                            return hooks.cancelReturnCode(cancelled);
                        }))
                .then(LiteralArgumentBuilder.<S>literal(ChronosCommandLiterals.SPEEDTEST)
                        .then(RequiredArgumentBuilder.<S, Integer>argument("s", integerArgument())
                                .executes(ctx -> {
                                    int s = ctx.getArgument("s", Integer.class);
                                    EnqueueResult start = ChronosCommandActions.tryStartSpeedtest(s);
                                    if (start == EnqueueResult.ALREADY_RUNNING) {
                                        hooks.feedback(
                                                ctx.getSource(),
                                                ChronosCommandActions.messageSpeedtestAlreadyRunning(),
                                                false);
                                    } else if (start == EnqueueResult.NO_RUNTIME) {
                                        hooks.feedback(
                                                ctx.getSource(),
                                                ChronosCommandActions.messageRuntimeInactive(),
                                                false);
                                    }
                                    return hooks.backupReturnCode(start == EnqueueResult.QUEUED);
                                })))
                .then(LiteralArgumentBuilder.<S>literal(ChronosCommandLiterals.LIST)
                        .executes(ctx -> {
                            hooks.feedback(
                                    ctx.getSource(),
                                    ChronosCommandActions.tryListBackups(),
                                    false);
                            return hooks.successReturnCode();
                        }))
                .then(LiteralArgumentBuilder.<S>literal(ChronosCommandLiterals.EXPORT)
                        .then(exportTag))
                .then(LiteralArgumentBuilder.<S>literal(ChronosCommandLiterals.RELOAD)
                        .executes(ctx -> {
                            boolean applied = ChronosCommandActions.tryReloadConfig();
                            hooks.feedback(
                                    ctx.getSource(),
                                    applied
                                            ? ChronosCommandActions.messageReloadApplied()
                                            : ChronosCommandActions.messageReloadFailed(),
                                    false);
                            return hooks.successReturnCode();
                        }));
    }

    /**
     * Export-tag tab complete, newest first. Bypasses
     * {@link SuggestionsBuilder#build()} / {@link Suggestions#create}, which
     * re-sort suggestions A-Z (oldest timestamp tags on top).
     */
    public static CompletableFuture<Suggestions> suggestExportTags(SuggestionsBuilder builder) {
        List<String> tags = ChronosCommandActions.suggestExportTags(builder.getRemaining());
        if (tags.isEmpty())
            return Suggestions.empty();

        String remaining = builder.getRemaining();
        StringRange range = StringRange.between(builder.getStart(), builder.getInput().length());
        List<Suggestion> suggestions = new ArrayList<Suggestion>(tags.size());
        for (String tag : tags) {
            if (tag.equals(remaining))
                continue;
            suggestions.add(new Suggestion(range, tag));
        }
        return CompletableFuture.completedFuture(new Suggestions(range, suggestions));
    }

    public static <S> void register(CommandDispatcher<S> dispatcher, Hooks<S> hooks) {
        dispatcher.register(buildRoot(hooks));
    }

    @SuppressWarnings("unchecked")
    private static <S> Predicate<S> requirementPredicate(Hooks<S> hooks) {
        if (USE_MC_SERIALIZABLE_ARGS) {
            return (Predicate<S>) invokeMcSerializable("chronosRequires");
        }
        return hooks::mayExecuteChronos;
    }

    @SuppressWarnings("unchecked")
    private static ArgumentType<Integer> integerArgument() {
        if (USE_MC_SERIALIZABLE_ARGS) {
            return (ArgumentType<Integer>) invokeMcSerializable("integer");
        }
        return IntegerArgumentType.integer();
    }

    @SuppressWarnings("unchecked")
    private static ArgumentType<String> wordArgument() {
        if (USE_MC_SERIALIZABLE_ARGS) {
            return (ArgumentType<String>) invokeMcSerializable("word");
        }
        return StringArgumentType.word();
    }

    private static boolean mcSerializableArgsAvailable() {
        try {
            // The helper class ships in all 26.x jars, but IntegerArgument / StringArgument
            // only exist on 26.4+.
            Class.forName("com.magicjinn.chronos.shell.ChronosMcSerializableArgs")
                    .getMethod("integer")
                    .invoke(null);
            return true;
        } catch (Throwable t) {
            // ClassNotFoundException, NoClassDefFoundError, InvocationTargetException, etc.
            return false;
        }
    }

    private static Object invokeMcSerializable(String method) {
        try {
            return Class.forName("com.magicjinn.chronos.shell.ChronosMcSerializableArgs")
                    .getMethod(method)
                    .invoke(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("ChronosMcSerializableArgs." + method + "()", e);
        }
    }
}

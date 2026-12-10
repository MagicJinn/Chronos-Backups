package com.magicjinn.chronos.shell;

import com.magicjinn.chronos.core.BackupRuntimeContext;
import com.magicjinn.chronos.core.BackupWorldController;
import com.magicjinn.chronos.core.Scheduler;
import com.magicjinn.chronos.core.Scheduler.EnqueueResult;

/** Shared execution flow for legacy (pre-Brigadier) Chronos command adapters. */
public final class LegacyCommandSupport {
    private LegacyCommandSupport() {}

    public interface MessageSink {
        void send(String message);
    }

    public static void execute(String[] args, MessageSink sink) throws UnknownSubcommandException {
        if (args.length == 0) {
            sink.send(ChronosCommandActions.messageChronosUsage());
            return;
        }

        String subcommand = args[0];
        if (ChronosCommandLiterals.BACKUP.equalsIgnoreCase(subcommand)) {
            EnqueueResult start = ChronosCommandActions.tryStartManualBackup();
            if (start == EnqueueResult.ALREADY_RUNNING) {
                sink.send(ChronosCommandActions.messageManualBackupAlreadyRunning());
            } else if (start == EnqueueResult.NO_RUNTIME) {
                sink.send(ChronosCommandActions.messageRuntimeInactive());
            }
            return;
        }

        if (ChronosCommandLiterals.CANCEL.equalsIgnoreCase(subcommand)) {
            if (!ChronosCommandActions.requestCancelInFlightBackup()) {
                sink.send(ChronosCommandActions.messageCancelNothingRunning());
            }
            return;
        }

        if (ChronosCommandLiterals.SPEEDTEST.equalsIgnoreCase(subcommand)) {
            if (args.length < 2) {
                sink.send(ChronosCommandActions.messageSpeedtestUsage());
                return;
            }
            try {
                int s = Integer.parseInt(args[1]);
                EnqueueResult start = ChronosCommandActions.tryStartSpeedtest(s);
                if (start == EnqueueResult.ALREADY_RUNNING) {
                    sink.send(ChronosCommandActions.messageSpeedtestAlreadyRunning());
                } else if (start == EnqueueResult.NO_RUNTIME) {
                    sink.send(ChronosCommandActions.messageRuntimeInactive());
                }
            } catch (NumberFormatException e) {
                sink.send(ChronosCommandActions.messageSpeedtestInvalidInteger(args[1]));
            }
            return;
        }

        if (ChronosCommandLiterals.LIST.equalsIgnoreCase(subcommand)) {
            sink.send(ChronosCommandActions.tryListBackups());
            return;
        }

        if (ChronosCommandLiterals.EXPORT.equalsIgnoreCase(subcommand)) {
            if (args.length < 2) {
                sink.send(ChronosCommandActions.messageExportUsage());
                return;
            }
            sink.send(ChronosCommandActions.tryExportGitBackup(args[1]));
            return;
        }

        if (ChronosCommandLiterals.RELOAD.equalsIgnoreCase(subcommand)) {
            if (ChronosCommandActions.tryReloadConfig()) {
                sink.send(ChronosCommandActions.messageReloadApplied());
            } else {
                sink.send(ChronosCommandActions.messageReloadFailed());
            }
            return;
        }

        if (ChronosCommandLiterals.TEST_PLACE_MARKER.equalsIgnoreCase(subcommand)) {
            if (!TestServersSupport.enabled()) {
                throw new UnknownSubcommandException(ChronosCommandActions.messageUnknownSubcommand(subcommand));
            }
            BackupRuntimeContext context = Scheduler.tryGetRuntimeContext();
            if (context == null) {
                sink.send(ChronosCommandActions.messageRuntimeInactive());
                return;
            }
            BackupWorldController worldController = context.getWorldController();
            if (worldController == null
                    || !worldController.placeTestMarkerBlock(context.getServerHandle())) {
                sink.send("Chronos test marker placement failed.");
            } else {
                sink.send("Chronos test marker placed.");
            }
            return;
        }

        throw new UnknownSubcommandException(ChronosCommandActions.messageUnknownSubcommand(subcommand));
    }

    public static final class UnknownSubcommandException extends Exception {
        private static final long serialVersionUID = 1L;

        public UnknownSubcommandException(String message) {
            super(message);
        }
    }
}

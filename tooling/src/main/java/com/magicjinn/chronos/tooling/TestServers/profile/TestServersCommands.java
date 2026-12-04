package com.magicjinn.chronos.tooling.TestServers.profile;

import java.io.IOException;

import com.magicjinn.chronos.tooling.TestServers.TestServersConsole;
import com.magicjinn.chronos.tooling.TestServers.docker.DockerMinecraftServer;
import com.magicjinn.chronos.tooling.TestServers.rcon.RconClient;

public final class TestServersCommands {
    private static final long RCON_SEND_DELAY_MS = 2_000;
    private static final int RCON_SEND_MAX_ATTEMPTS = 5;
    private static final long RCON_SEND_RETRY_MS = 3_000;

    private TestServersCommands() {}

    public static void sendConsole(DockerMinecraftServer server, String command, boolean finalAttempt) {
        try {
            Thread.sleep(RCON_SEND_DELAY_MS);
            for (int attempt = 1; attempt <= RCON_SEND_MAX_ATTEMPTS; attempt++) {
                try {
                    RconClient.TestCommandResult result = RconClient.sendTestCommand(server, command);
                    if (attempt > 1) {
                        TestServersConsole.info(result.delivery() + " delivered on attempt " + attempt);
                    } else if (!"console".equals(result.delivery())) {
                        TestServersConsole.info("Delivered via " + result.delivery());
                    }
                    if (!result.response().isBlank()) {
                        TestServersConsole.info(result.delivery() + " response: " + result.response().trim());
                    }
                    return;
                } catch (IOException e) {
                    if (RconClient.isBenignShutdownIoMessage(e.getMessage())) {
                        return;
                    }
                    if (attempt < RCON_SEND_MAX_ATTEMPTS) {
                        logAttemptIssue(finalAttempt,
                                "Command attempt " + attempt + " failed for " + server.containerName() + ": "
                                        + e.getMessage());
                        Thread.sleep(RCON_SEND_RETRY_MS);
                    } else {
                        TestServersConsole.warn("Failed to send test command to " + server.containerName()
                                + " after " + RCON_SEND_MAX_ATTEMPTS + " attempts: " + e.getMessage());
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void logAttemptIssue(boolean finalAttempt, String message) {
        if (finalAttempt) {
            TestServersConsole.failure("FAILURE: " + message);
        } else {
            TestServersConsole.retry(message);
        }
    }
}
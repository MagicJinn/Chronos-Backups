package com.magicjinn.chronos.tooling.TestServers.profile;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.magicjinn.chronos.tooling.TestServers.TestServersConsole;
import com.magicjinn.chronos.tooling.TestServers.docker.DockerMinecraftServer;
import com.magicjinn.chronos.tooling.TestServers.profile.TestServersDefinitions.Bootstrap;
import com.magicjinn.chronos.tooling.TestServers.profile.TestServersDefinitions.Stage;
import com.magicjinn.chronos.tooling.TestServers.profile.TestServersDefinitions.TestSet;
import com.magicjinn.chronos.tooling.TestServers.profile.TestServersDefinitions.Teardown;
import com.magicjinn.chronos.tooling.TestServers.rcon.RconClient;

/** Runs one test set against a warm session and shared log hub. */
public final class TestSetRunner {
    private static final long BOOTSTRAP_TIMEOUT_MS = 900_000L;
    private static final long POLL_MS = 400L;

    private TestSetRunner() {}

    public static String run(
            TestServersSession session,
            TestSet testSet,
            SessionLogHub hub,
            MarkersCatalog markers,
            List<String> abortPhrases,
            List<String> worryHitsOut,
            boolean skipBootstrap,
            boolean finalAttempt)
            throws IOException, InterruptedException {
        DockerMinecraftServer server = session.server();
        TestServersConsole.info("Test set " + testSet.id + ": " + testSet.title);

        if (!skipBootstrap && testSet.bootstrap != null) {
            String bootFailure = waitForBootstrap(server, hub, markers, testSet.bootstrap, abortPhrases, finalAttempt);
            if (bootFailure != null) {
                return bootFailure;
            }
        }

        Set<String> worrySeen = new HashSet<>();
        for (Stage stage : testSet.stages) {
            String stageFailure = runStage(server, hub, markers, abortPhrases, worrySeen, worryHitsOut, stage,
                    finalAttempt);
            if (stageFailure != null) {
                return testSet.id + "/" + stage.id + ": " + stageFailure;
            }
        }

        Teardown teardown = testSet.teardown == null ? new Teardown() : testSet.teardown;
        session.stopServerIfNeeded(teardown.stopServer);
        return null;
    }

    private static String waitForBootstrap(
            DockerMinecraftServer server,
            SessionLogHub hub,
            MarkersCatalog markers,
            Bootstrap bootstrap,
            List<String> abortPhrases,
            boolean finalAttempt)
            throws InterruptedException {
        List<String> ready = markers.resolveGroups(bootstrap.readyMarkerGroups);
        if (ready.isEmpty()) {
            return null;
        }
        boolean[] seen = new boolean[ready.size()];
        long deadline = System.currentTimeMillis() + BOOTSTRAP_TIMEOUT_MS;
        TestServersConsole.info("Waiting for " + ready.size() + " boot ready markers...");
        while (System.currentTimeMillis() < deadline) {
            if (!server.isContainerRunning()) {
                return "container exited during bootstrap";
            }
            List<String> lines = hub.snapshot();
            for (int i = 0; i < ready.size(); i++) {
                if (seen[i]) {
                    continue;
                }
                String phrase = ready.get(i);
                for (String line : lines) {
                    if (LogCondition.containsIgnoreCase(line, phrase)) {
                        seen[i] = true;
                        TestServersConsole.info("Ready marker hit: " + phrase);
                        break;
                    }
                }
            }
            String abort = firstAbortHit(lines, abortPhrases, 0);
            if (abort != null) {
                logAbort(finalAttempt, abort);
                RconClient.stopServer(server);
                return "abort marker during bootstrap: " + abort;
            }
            if (allTrue(seen)) {
                return null;
            }
            hub.waitForNewLines(POLL_MS);
        }
        return "timed out waiting for boot ready markers";
    }

    private static String runStage(
            DockerMinecraftServer server,
            SessionLogHub hub,
            MarkersCatalog markers,
            List<String> abortPhrases,
            Set<String> worrySeen,
            List<String> worryHitsOut,
            Stage stage,
            boolean finalAttempt)
            throws IOException, InterruptedException {
        TestServersConsole.info("Stage " + stage.id);
        int stageStart = hub.lineCount();
        for (Map<String, Object> action : stage.actions) {
            executeAction(server, action);
        }

        if (stage.completeAfterActions) {
            TestServersConsole.success("Stage passed: " + stage.id);
            return null;
        }

        long deadline = System.currentTimeMillis() + stage.timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (!server.isContainerRunning()) {
                return "container exited during stage";
            }
            long idle = System.currentTimeMillis() - hub.lastLogMs();
            if (idle >= hub.idleTimeoutMs()) {
                return "idle timeout (" + (idle / 1000) + "s) waiting for stage completion";
            }

            List<String> lines = hub.snapshot();
            String abort = firstAbortHit(lines, abortPhrases, stageStart);
            if (abort != null) {
                logAbort(finalAttempt, abort);
                RconClient.stopServer(server);
                return "abort marker: " + abort;
            }
            if (stage.failureWhen != null
                    && stage.failureWhen.matchesAnyLineSince(lines, stageStart, markers)) {
                RconClient.stopServer(server);
                return "failure marker in stage logs";
            }
            collectWorry(stage.warnWhen, lines, stageStart, markers, worrySeen, worryHitsOut);

            if (stage.completeWhen != null
                    && stage.completeWhen.satisfiedSince(lines, stageStart, markers)) {
                break;
            }
            hub.waitForNewLines(POLL_MS);
        }

        List<String> lines = hub.snapshot();
        if (stage.completeWhen != null
                && !stage.completeWhen.satisfiedSince(lines, stageStart, markers)) {
            return "timed out before stage completion";
        }
        if (stage.successWhen != null
                && !stage.successWhen.satisfiedSince(lines, stageStart, markers)) {
            return "stage success conditions not met";
        }
        TestServersConsole.success("Stage passed: " + stage.id);
        return null;
    }

  private static void executeAction(DockerMinecraftServer server, Map<String, Object> action)
      throws IOException {
    if (action.containsKey("delayMs")) {
      Object raw = action.get("delayMs");
      long ms = raw instanceof Number n ? n.longValue() : Long.parseLong(String.valueOf(raw));
      try {
        Thread.sleep(ms);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IOException("Interrupted during delay", e);
      }
      return;
    }
    if (action.containsKey("console")) {
      String command = String.valueOf(action.get("console"));
      TestServersCommands.sendConsole(server, command, true);
      return;
    }
    if (action.containsKey("patchChronosToml")) {
      @SuppressWarnings("unchecked")
      Map<String, Object> patch =
          (Map<String, Object>) action.get("patchChronosToml");
      Path chronos =
          server.dataDir().resolve("config").resolve("chronos.toml");
      ChronosTomlPatch.apply(chronos, ChronosTomlPatch.castPatch(patch));
      return;
    }
    if (action.containsKey("writeChronosToml")) {
      String body = String.valueOf(action.get("writeChronosToml"));
      Path chronos =
          server.dataDir().resolve("config").resolve("chronos.toml");
      ChronosTomlPatch.writeSeed(chronos, body);
      return;
    }
    if (Boolean.TRUE.equals(action.get("verifyLegacyChunkMarker"))) {
      LegacyChunkBackupVerifier.verifyLatestBackup(server.dataDir());
      return;
    }
    throw new IOException("Unknown stage action: " + action.keySet());
  }

    private static void collectWorry(
            LogCondition warnWhen,
            List<String> lines,
            int since,
            MarkersCatalog markers,
            Set<String> worrySeen,
            List<String> worryHitsOut) {
        if (warnWhen == null) {
            return;
        }
        for (int i = since; i < lines.size(); i++) {
            String line = lines.get(i);
            if (warnWhen.matchesLine(line, markers)) {
                String key = line.trim();
                if (worrySeen.add(key)) {
                    TestServersConsole.warn(line.trim());
                    worryHitsOut.add(line.trim());
                }
            }
        }
    }

    private static String firstAbortHit(List<String> lines, List<String> abortPhrases, int sinceIndex) {
        if (abortPhrases.isEmpty()) {
            return null;
        }
        for (int i = Math.max(0, sinceIndex); i < lines.size(); i++) {
            String line = lines.get(i);
            if (MarkersCatalog.lineMatchesAny(line, abortPhrases)) {
                return line.trim();
            }
        }
        return null;
    }

    private static void logAbort(boolean finalAttempt, String marker) {
        if (finalAttempt) {
            TestServersConsole.failure("Abort marker hit: " + marker);
        } else {
            TestServersConsole.retry("Abort marker hit: " + marker);
        }
    }

    private static boolean allTrue(boolean[] seen) {
        for (boolean b : seen) {
            if (!b) {
                return false;
            }
        }
        return true;
    }
}
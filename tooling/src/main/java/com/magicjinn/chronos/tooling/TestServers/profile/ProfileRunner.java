package com.magicjinn.chronos.tooling.TestServers.profile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.magicjinn.chronos.tooling.TestServers.TestServersConsole;
import com.magicjinn.chronos.tooling.TestServers.docker.DockerMinecraftServer;
import com.magicjinn.chronos.tooling.TestServers.profile.TestServersDefinitions.RunProfile;
import com.magicjinn.chronos.tooling.TestServers.profile.TestServersDefinitions.TestSet;
import com.magicjinn.chronos.tooling.TestServers.profile.TestServersDefinitions.TestSetRef;
import com.magicjinn.chronos.tooling.TestServers.rcon.RconClient;

/** Runs one run profile on a single Docker target (one session, chained test sets). */
public final class ProfileRunner {
    private static final long DEFAULT_IDLE_MS = 60_000L;

    private ProfileRunner() {}

    public static ProfileResult runProfile(
            RunProfile profile,
            DockerMinecraftServer server,
            Set<Integer> usedPorts,
            MarkersCatalog markers,
            boolean finalAttempt)
            throws IOException, InterruptedException {
        List<String> worries = new ArrayList<>();
        List<String> longShutdown =
                markers.resolveGroups(profile.longShutdownMarkerGroups);
        TestServersSession session = new TestServersSession(server, usedPorts);
        SessionLogHub hub = null;
        try {
            for (TestSetRef ref : profile.testSets) {
                TestSet testSet = TestServersDefinitions.loadTestSet(ref.id);
                List<String> abortPhrases = abortPhrasesFor(testSet, markers);
                String entry = ref.entry == null ? "warm-continue" : ref.entry.trim().toLowerCase();

                if ("cold".equals(entry)) {
                    String seed = testSet.bootstrap == null ? null : testSet.bootstrap.seedChronosToml;
                    session.coldBoot(seed);
                    if (hub == null) {
                        hub = new SessionLogHub(server, longShutdown, DEFAULT_IDLE_MS);
                    }
                } else if ("warm-continue".equals(entry)) {
                    session.ensureWarmContinue();
                    if (hub == null) {
                        return ProfileResult.fail(
                                "warm-continue without an active session", worries, session.coldBoots());
                    }
                } else {
                    return ProfileResult.fail("Unsupported entry mode: " + entry, worries, session.coldBoots());
                }

                boolean skipBootstrap =
                        !"cold".equals(entry) && testSet.skipBootstrapWhenWarm;
                String failure = TestSetRunner.run(
                        session,
                        testSet,
                        hub,
                        markers,
                        abortPhrases,
                        worries,
                        skipBootstrap,
                        finalAttempt);
                if (failure != null) {
                    return ProfileResult.fail(profile.id + "/" + failure, worries, session.coldBoots());
                }
            }

            if (profile.stopServerAfterProfile) {
                RconClient.stopServer(server);
                waitForContainerStop(server, 180_000L);
            }
            if (session.coldBoots() > profile.bootsPerTarget) {
                TestServersConsole.warn(
                        "Profile "
                                + profile.id
                                + " used "
                                + session.coldBoots()
                                + " cold boots (budget "
                                + profile.bootsPerTarget
                                + ")");
            }
            return ProfileResult.pass(worries, session.coldBoots());
        } finally {
            if (hub != null) {
                hub.close();
            }
        }
    }

    private static void waitForContainerStop(DockerMinecraftServer server, long timeoutMs)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (!server.isContainerRunning()) {
                return;
            }
            Thread.sleep(500L);
        }
    }

    private static List<String> abortPhrasesFor(TestSet testSet, MarkersCatalog markers) {
        if (testSet.bootstrap == null) {
            return List.of();
        }
        return markers.resolveGroups(testSet.bootstrap.abortMarkerGroups);
    }

    public record ProfileResult(boolean passed, String failureReason, List<String> worries, int coldBoots) {
        public static ProfileResult pass(List<String> worries, int coldBoots) {
            return new ProfileResult(true, null, worries, coldBoots);
        }

        public static ProfileResult fail(String reason, List<String> worries, int coldBoots) {
            return new ProfileResult(false, reason, worries, coldBoots);
        }
    }
}
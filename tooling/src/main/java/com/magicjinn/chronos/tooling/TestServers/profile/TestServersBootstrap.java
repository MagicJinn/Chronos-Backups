package com.magicjinn.chronos.tooling.TestServers.profile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;

import com.magicjinn.chronos.tooling.TestServers.TestServersConsole;
import com.magicjinn.chronos.tooling.TestServers.docker.DockerMinecraftServer;

/** Docker container startup for TestServers sessions. */
public final class TestServersBootstrap {
    private TestServersBootstrap() {}

    public static void startDockerContainer(DockerMinecraftServer server, Set<Integer> usedPorts) throws IOException {
        assignServerPorts(server, usedPorts);
        try {
            server.createDockerContainer();
        } catch (IOException firstFailure) {
            if (!isDockerPortBindFailure(firstFailure)) {
                throw firstFailure;
            }
            TestServersConsole.retry(
                    "Docker port bind failed for " + server.containerName() + "; retrying with new ports...");
            server.releasePorts(usedPorts);
            assignServerPorts(server, usedPorts);
            try {
                server.createDockerContainer();
            } catch (IOException secondFailure) {
                if (!isDockerPortBindFailure(secondFailure)) {
                    throw secondFailure;
                }
                TestServersConsole.retry("Port bind failed again for " + server.containerName()
                        + "; removing stale chronos containers and retrying once more...");
                server.releasePorts(usedPorts);
                removeStaleChronosContainers();
                assignServerPorts(server, usedPorts);
                server.createDockerContainer();
            }
        }
    }

    private static void assignServerPorts(DockerMinecraftServer server, Set<Integer> usedPorts) throws IOException {
        server.assignPorts(usedPorts);
        TestServersConsole.info("Ports assigned for " + server.containerName()
                + " (game port: " + server.getGamePort() + ", RCON port: " + server.getRconPort() + ')');
    }

    private static boolean isDockerPortBindFailure(IOException e) {
        String message = e.getMessage();
        return message != null && message.contains("(exit 125)");
    }

    private static void removeStaleChronosContainers() throws IOException {
        try {
            Process list = new ProcessBuilder("docker", "ps", "-aq", "--filter", "name=chronos-")
                    .redirectErrorStream(true)
                    .start();
            String output = new String(list.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            if (list.waitFor() != 0 || output.isBlank()) {
                return;
            }
            for (String id : output.split("\\R")) {
                if (id.isBlank()) {
                    continue;
                }
                Process rm = new ProcessBuilder("docker", "rm", "-f", id)
                        .redirectErrorStream(true)
                        .start();
                rm.waitFor();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while removing stale chronos containers", e);
        }
    }
}
package com.magicjinn.chronos.tooling.TestServers.profile;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Set;

import com.magicjinn.chronos.tooling.TestServers.docker.DockerMinecraftServer;

/** One Docker target for a run profile: tracks cold boots and container warmth. */
public final class TestServersSession {
    private final DockerMinecraftServer server;
    private final Set<Integer> usedPorts;
    private int coldBoots;
    private boolean jvmWarm;

    public TestServersSession(DockerMinecraftServer server, Set<Integer> usedPorts) {
        this.server = server;
        this.usedPorts = usedPorts;
    }

    public DockerMinecraftServer server() {
        return server;
    }

    public Path chronosTomlPath() {
        return server.dataDir().resolve("config").resolve("chronos.toml");
    }

    public int coldBoots() {
        return coldBoots;
    }

    public boolean isWarm() {
        return jvmWarm;
    }

    public void coldBoot(String seedChronosToml) throws IOException {
        if (seedChronosToml != null && !seedChronosToml.isBlank()) {
            ChronosTomlPatch.writeSeed(chronosTomlPath(), seedChronosToml);
        }
        TestServersBootstrap.startDockerContainer(server, usedPorts);
        coldBoots++;
        jvmWarm = true;
    }

    public void ensureWarmContinue() throws IOException {
        if (!jvmWarm) {
            throw new IOException("warm-continue requested but session is not warm");
        }
        if (!server.isContainerRunning()) {
            throw new IOException("warm-continue requested but container is not running");
        }
    }

    public void stopServerIfNeeded(boolean stop) {
        if (stop) {
            com.magicjinn.chronos.tooling.TestServers.rcon.RconClient.stopServer(server);
        }
    }

    public void removeContainer() throws IOException {
        jvmWarm = false;
        server.removeDockerContainer();
    }
}
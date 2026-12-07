package com.magicjinn.chronos.tooling.TestServers.profile;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import com.magicjinn.chronos.tooling.TestServers.docker.DockerContainerLogs;
import com.magicjinn.chronos.tooling.TestServers.docker.DockerMinecraftServer;

/** Thread-safe capture of container log lines for the lifetime of a profile session. */
public final class SessionLogHub implements Closeable {
    private final List<String> lines = new ArrayList<>();
    private final Closeable logFollower;
    private final AtomicLong lastLogMs = new AtomicLong(System.currentTimeMillis());
    private final AtomicLong idleTimeoutMs;

    public SessionLogHub(
            DockerMinecraftServer server,
            List<String> longShutdownMarkers,
            long defaultIdleTimeoutMs)
            throws IOException {
        this.idleTimeoutMs = new AtomicLong(defaultIdleTimeoutMs);
        logFollower = DockerContainerLogs.followContainer(server.containerName(), line -> {
            lastLogMs.set(System.currentTimeMillis());
            for (String marker : longShutdownMarkers) {
                if (marker != null && !marker.isBlank() && line.contains(marker)) {
                    idleTimeoutMs.set(defaultIdleTimeoutMs * 5);
                    break;
                }
            }
            synchronized (lines) {
                lines.add(line);
                lines.notifyAll();
            }
        });
    }

    public int lineCount() {
        synchronized (lines) {
            return lines.size();
        }
    }

    public List<String> snapshot() {
        synchronized (lines) {
            return List.copyOf(lines);
        }
    }

    public void waitForNewLines(long waitMs) throws InterruptedException {
        synchronized (lines) {
            lines.wait(waitMs);
        }
    }

    public long lastLogMs() {
        return lastLogMs.get();
    }

    public long idleTimeoutMs() {
        return idleTimeoutMs.get();
    }

    @Override
    public void close() throws IOException {
        logFollower.close();
    }
}
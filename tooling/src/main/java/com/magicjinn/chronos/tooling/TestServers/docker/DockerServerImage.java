package com.magicjinn.chronos.tooling.TestServers.docker;

import com.magicjinn.chronos.tooling.TestServers.ChronosJavaMatrix;
import com.magicjinn.chronos.tooling.TestServers.TestServers;

import java.io.IOException;

/**
 * Resolves itzg/minecraft-server image refs ({@code image:java<major>}) from
 * the Java matrix, with optional compile-group overrides.
 */
public final class DockerServerImage {
    private static final String DOCKER_IMAGE = "itzg/minecraft-server";
    private static final ChronosJavaMatrix JAVA = loadJavaMatrix();

    private DockerServerImage() {
    }

    public static String imageFor(String minecraftVersion) {
        return DOCKER_IMAGE + ":java" + JAVA.runtimeJavaMajor(minecraftVersion);
    }

    public static String imageFor(String minecraftVersion, String overrideImage) {
        if (overrideImage != null && !overrideImage.isBlank()) {
            return overrideImage;
        }
        return imageFor(minecraftVersion);
    }

    /**
     * Accepts a full image ref ({@code repo/name:tag@sha256:...}) or a tag/digest
     * relative to {@code itzg/minecraft-server} ({@code java8@sha256:...}).
     */
    public static String resolveImageRef(String imageOrTag) {
        String trimmed = imageOrTag.trim();
        if (trimmed.contains("/"))
            return trimmed;

        return DOCKER_IMAGE + ":" + trimmed;
    }

    private static ChronosJavaMatrix loadJavaMatrix() {
        try {
            return ChronosJavaMatrix.load(TestServers.ROOT.resolve("gradle/chronos-java-matrix.json"));
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }
}

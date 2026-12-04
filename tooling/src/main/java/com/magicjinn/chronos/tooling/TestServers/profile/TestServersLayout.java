package com.magicjinn.chronos.tooling.TestServers.profile;

import java.nio.file.Path;

import com.magicjinn.chronos.tooling.TestServers.TestServers;

/** Paths under {@code tooling/testservers/} in the repository root. */
public final class TestServersLayout {
    public static final Path ROOT = TestServers.ROOT.resolve("tooling/testservers");
    public static final Path MARKERS_DIR = ROOT.resolve("markers");
    public static final Path SETS_DIR = ROOT.resolve("sets");
    public static final Path PROFILES_DIR = ROOT.resolve("profiles");

    private TestServersLayout() {}
}
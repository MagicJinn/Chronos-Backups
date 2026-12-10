package com.magicjinn.chronos.shell;

/** System-property gate for Chronos Docker test-server hooks. */
public final class TestServersSupport {
    private TestServersSupport() {}

    public static final int MARKER_X = 0;
    public static final int MARKER_Y = 64;
    public static final int MARKER_Z = 0;
    /** Legacy numeric block id for {@code Blocks.gold_block} in 1.7.x–1.12.x. */
    public static final int MARKER_BLOCK_ID = 41;

    public static boolean enabled() {
        return Boolean.getBoolean("chronos.testServers");
    }
}
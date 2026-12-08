package com.magicjinn.chronos.core.config;

/**
 * How each backup snapshot is stored on disk.
 */
public enum CompressionMethod {
    /** Uncompressed backup stored in a folder. */
    NONE,
    /** Compressed backup stored in a zip file. */
    ZIP,
    /** Compressed backup stored in a 7z file (LZMA2 via native rust-pruner). */
    SEVENZ,
    /**
     * Incremental Git repository under the world backup folder.
     * Unchanged files are content-addressed across snapshots (space) and skipped
     * before copy/prune when the pre-prune source hash matches (speed).
     */
    GIT;

    /** TOML / config string for this method ({@code "7z"} for {@link #SEVENZ}). */
    public String toTomlValue() {
        if (this == SEVENZ)
            return "7z";
        return name().toLowerCase();
    }

    /** Whether this method copies into a cache then writes a single archive file. */
    public boolean usesArchiveCache() {
        return this == ZIP || this == SEVENZ;
    }

    public static CompressionMethod fromTomlValue(Object raw, CompressionMethod fallback) {
        if (raw == null)
            return fallback;

        String s = raw.toString().trim();

        if (s.isEmpty())
            return fallback;

        if ("none".equalsIgnoreCase(s))
            return NONE;

        if ("zip".equalsIgnoreCase(s))
            return ZIP;

        if ("7z".equalsIgnoreCase(s)
                || "7zip".equalsIgnoreCase(s)
                || "sevenz".equalsIgnoreCase(s))
            return SEVENZ;

        if ("git".equalsIgnoreCase(s))
            return GIT;

        return fallback;
    }
}

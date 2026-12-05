package com.magicjinn.chronos.core.git;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class SourceManifestTest {
    @TempDir
    Path temp;

    @Test
    void hashConfigFileStableForSameBytes() throws Exception {
        Path file = temp.resolve("chronos.toml");
        Files.write(file, "pruneChunks = true\n".getBytes(StandardCharsets.UTF_8));
        assertEquals(SourceManifest.hashConfigFile(file), SourceManifest.hashConfigFile(file));
    }

    @Test
    void hashConfigFileChangesWhenFileChanges() throws Exception {
        Path file = temp.resolve("chronos.toml");
        Files.write(file, "pruneChunks = true\n".getBytes(StandardCharsets.UTF_8));
        String before = SourceManifest.hashConfigFile(file);
        Files.write(file, "pruneChunks = false\n".getBytes(StandardCharsets.UTF_8));
        assertNotEquals(before, SourceManifest.hashConfigFile(file));
        assertFalse(new SourceManifest().policyMatches(before));
    }

    @Test
    void hashConfigFileMissingIsEmpty() {
        assertEquals("", SourceManifest.hashConfigFile(temp.resolve("missing.toml")));
    }

    @Test
    void roundTripSaveLoad() throws Exception {
        Path path = temp.resolve(".chronos").resolve("source-manifest.json");
        SourceManifest m = SourceManifest.empty("abc123");
        m.files.put("region/r.0.0.mca", new SourceManifest.FileEntry("deadbeefcafebabe", 4096));
        m.save(path);

        SourceManifest loaded = SourceManifest.load(path);
        assertEquals(SourceManifest.SCHEMA_VERSION, loaded.version);
        assertEquals("abc123", loaded.prunePolicyHash);
        assertTrue(loaded.policyMatches("abc123"));
        assertEquals("deadbeefcafebabe", loaded.files.get("region/r.0.0.mca").hash);
        assertEquals(4096L, loaded.files.get("region/r.0.0.mca").size);
    }
}

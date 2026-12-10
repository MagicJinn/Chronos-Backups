package com.magicjinn.chronos.tooling.TestServers.profile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Locale;
import java.util.stream.Stream;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import com.magicjinn.chronos.tooling.TestServers.TestServersConsole;

/** Reads a gold-block marker from the newest Chronos zip backup's region data. */
public final class LegacyChunkBackupVerifier {
    static final int MARKER_X = 0;
    static final int MARKER_Y = 64;
    static final int MARKER_Z = 0;
    static final int MARKER_BLOCK_ID = 41;

    private LegacyChunkBackupVerifier() {}

    public static void verifyLatestBackup(Path serverDataDir) throws IOException {
        Path backupsRoot = serverDataDir.resolve("backups");
        Path latestZip = findNewestZip(backupsRoot);
        if (latestZip == null) {
            throw new IOException("No backup zip found under " + backupsRoot);
        }
        String regionFileName = regionFileNameFor(MARKER_X, MARKER_Z);
        byte[] chunkPayload = readZipRegionBytes(latestZip, regionFileName);
        if (chunkPayload == null) {
            throw new IOException("Region " + regionFileName + " missing in " + latestZip.getFileName());
        }
        int blockId = readLegacyBlockId(chunkPayload, MARKER_X, MARKER_Y, MARKER_Z);
        TestServersConsole.info(
                "Verified " + latestZip.getFileName() + " marker block id at ("
                        + MARKER_X
                        + ","
                        + MARKER_Y
                        + ","
                        + MARKER_Z
                        + ") -> "
                        + blockId);
        if (blockId != MARKER_BLOCK_ID) {
            throw new IOException(
                    "Marker block id "
                            + blockId
                            + " != expected "
                            + MARKER_BLOCK_ID
                            + " in "
                            + latestZip.getFileName());
        }
        TestServersConsole.success("Legacy chunk flush verification passed for " + latestZip.getFileName());
        TestServersConsole.info("__CHRONOS_VERIFY_OK__");
    }

    private static Path findNewestZip(Path backupsRoot) throws IOException {
        if (!Files.isDirectory(backupsRoot)) {
            return null;
        }
        try (Stream<Path> walk = Files.walk(backupsRoot, 4)) {
            return walk.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip"))
                    .max(Comparator.comparingLong(path -> {
                        try {
                            return Files.getLastModifiedTime(path).toMillis();
                        } catch (IOException e) {
                            return 0L;
                        }
                    }))
                    .orElse(null);
        }
    }

    private static String regionFileNameFor(int blockX, int blockZ) {
        int regionX = Math.floorDiv(blockX, 512);
        int regionZ = Math.floorDiv(blockZ, 512);
        return String.format(Locale.ROOT, "r.%d.%d.mca", regionX, regionZ);
    }

    private static byte[] readZipRegionBytes(Path zipPath, String regionFileName) throws IOException {
        try (ZipInputStream zin = new ZipInputStream(Files.newInputStream(zipPath))) {
            ZipEntry entry;
            while ((entry = zin.getNextEntry()) != null) {
                String name = entry.getName().replace('\\', '/');
                if (name.endsWith("/region/" + regionFileName) || name.endsWith("region/" + regionFileName)) {
                    return zin.readAllBytes();
                }
            }
        }
        return null;
    }

    private static int readLegacyBlockId(byte[] regionFile, int x, int y, int z) throws IOException {
        int chunkX = Math.floorMod(x, 512) >> 4;
        int chunkZ = Math.floorMod(z, 512) >> 4;
        int offset = getChunkOffset(regionFile, chunkX, chunkZ);
        if (offset <= 0) {
            throw new IOException("Chunk sector missing for " + chunkX + "," + chunkZ);
        }
        int sectorCount = regionFile[offset + 3] & 0xFF;
        int payloadOffset = offset + 4;
        int length = ((regionFile[payloadOffset] & 0xFF) << 24)
                | ((regionFile[payloadOffset + 1] & 0xFF) << 16)
                | ((regionFile[payloadOffset + 2] & 0xFF) << 8)
                | (regionFile[payloadOffset + 3] & 0xFF);
        int compression = regionFile[payloadOffset + 4] & 0xFF;
        byte[] nbtBytes = regionFile;
        if (compression == 2) {
            byte[] compressed = new byte[length - 1];
            System.arraycopy(regionFile, payloadOffset + 5, compressed, 0, compressed.length);
            try (InputStream raw = new InflaterInputStream(new ByteArrayInputStream(compressed))) {
                nbtBytes = raw.readAllBytes();
            }
        } else if (compression != 1) {
            throw new IOException("Unsupported chunk compression type " + compression);
        } else {
            nbtBytes = new byte[length - 1];
            System.arraycopy(regionFile, payloadOffset + 5, nbtBytes, 0, nbtBytes.length);
        }
        return parseLegacyBlockId(nbtBytes, x & 15, y, z & 15);
    }

    private static int getChunkOffset(byte[] regionFile, int chunkX, int chunkZ) {
        int index = (chunkX + chunkZ * 32) * 4;
        int sector = ((regionFile[index] & 0xFF) << 16)
                | ((regionFile[index + 1] & 0xFF) << 8)
                | (regionFile[index + 2] & 0xFF);
        if (sector == 0) {
            return 0;
        }
        return sector * 4096;
    }

    /** Minimal parser for pre-flattening chunk section {@code Blocks} bytes. */
    private static int parseLegacyBlockId(byte[] nbt, int localX, int y, int localZ) throws IOException {
        int levelStart = indexOf(nbt, "Level");
        if (levelStart < 0) {
            throw new IOException("Chunk NBT missing Level tag");
        }
        int sectionsStart = indexOf(nbt, "Sections", levelStart);
        if (sectionsStart < 0) {
            throw new IOException("Chunk NBT missing Sections");
        }
        int sectionY = y >> 4;
        int cursor = sectionsStart;
        while (true) {
            int nextY = indexOf(nbt, "Y", cursor);
            if (nextY < 0) {
                break;
            }
            byte foundY = nbt[nextY + 3];
            int blocksTag = indexOf(nbt, "Blocks", nextY);
            if (blocksTag < 0) {
                cursor = nextY + 3;
                continue;
            }
            if (foundY == (byte) sectionY) {
                int arrayStart = blocksTag + 8;
                int index = (y & 15) * 256 + localZ * 16 + localX;
                if (arrayStart + index >= nbt.length) {
                    throw new IOException("Blocks array too small");
                }
                return nbt[arrayStart + index] & 0xFF;
            }
            cursor = blocksTag + 8;
        }
        throw new IOException("Section Y=" + sectionY + " not found in chunk NBT");
    }

    private static int indexOf(byte[] data, String ascii, int fromIndex) {
        byte[] needle = ascii.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        outer:
        for (int i = Math.max(0, fromIndex); i <= data.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (data[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static int indexOf(byte[] data, String ascii) {
        return indexOf(data, ascii, 0);
    }
}
package com.magicjinn.chronos.core.git;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.magicjinn.chronos.core.config.ModConfig;

/** End-to-end incremental git backup via {@link GitBackupEngine} and source scanning. */
final class GitBackupEngineIntegrationTest {
  @TempDir Path temp;

  private ModConfig previousConfig;

  @BeforeAll
  static void loadRustPruner() throws Exception {
    GitTestSupport.ensureRustPrunerLoaded();
  }

  @BeforeEach
  void setUp() {
    previousConfig = com.magicjinn.chronos.core.config.GitBackupTestConfig.peek();
    GitTestSupport.installGitTestConfig(true);
  }

  @AfterEach
  void tearDown() {
    GitTestSupport.restoreConfig(previousConfig);
  }

  @Test
  void firstBackupProducesSingleCleanCommit() throws Exception {
    Path world = temp.resolve("world");
    Path worktree = temp.resolve("git-backup");
    GitTestSupport.populateFakeWorld(world);

    GitTestSupport.runIncrementalBackup(
        world, worktree, "world-2026-07-18_12-00-00.000", "world");

    if (GitTestSupport.GitCli.isAvailable()) {
      assertEquals(1, GitTestSupport.GitCli.commitCount(worktree));
      GitTestSupport.GitCli.assertFsckClean(worktree);
      GitTestSupport.GitCli.assertCleanWorkingTree(worktree);
    }
  }

  @Test
  void incrementalBackupRecordsModifyDeleteAdd() throws Exception {
    Path world = temp.resolve("world");
    Path worktree = temp.resolve("git-backup");
    GitTestSupport.populateFakeWorld(world);

    GitTestSupport.runIncrementalBackup(world, worktree, "backup-v1", "world");
    Map<String, String> v1Worktree = GitTestSupport.hashFileTree(worktree);

    GitTestSupport.writeUtf8(world.resolve("level.dat"), "mutated-level");
    Files.deleteIfExists(world.resolve("region/r.0.1.mca"));
    GitTestSupport.writeUtf8(world.resolve("added-file.txt"), "new");

    GitTestSupport.runIncrementalBackup(world, worktree, "backup-v2", "world");

    if (GitTestSupport.GitCli.isAvailable()) {
      assertEquals(2, GitTestSupport.GitCli.commitCount(worktree));
      Map<String, String> diff = GitTestSupport.GitCli.diffNameStatus(worktree, "HEAD~1");
      assertEquals("M", diff.get("level.dat"));
      assertEquals("D", diff.get("region/r.0.1.mca"));
      assertEquals("A", diff.get("added-file.txt"));
      GitTestSupport.GitCli.assertFsckClean(worktree);
    }

    Path restoreDir = temp.resolve("restored-v1");
    GitBackupEngine.exportSnapshot(
        worktree, GitBackupRepository.tagNameForBackupId("backup-v1"), restoreDir);
    GitTestSupport.assertTreesMatch(v1Worktree, GitTestSupport.hashFileTree(restoreDir));
  }

  @Test
  void secondBackupWithNoWorldChangesIsSkipped() throws Exception {
    Path world = temp.resolve("world");
    Path worktree = temp.resolve("git-backup");
    GitTestSupport.populateFakeWorld(world);

    assertTrue(
        GitTestSupport.runIncrementalBackup(world, worktree, "backup-1", "world"),
        "first backup should commit");
    long gitBytesAfterFirst = GitTestSupport.gitDirSizeBytes(worktree);

    assertTrue(
        !GitTestSupport.runIncrementalBackup(world, worktree, "backup-2", "world"),
        "unchanged world should skip commit/tag");
    long gitBytesAfterSecond = GitTestSupport.gitDirSizeBytes(worktree);

    if (GitTestSupport.GitCli.isAvailable()) {
      assertEquals(1, GitTestSupport.GitCli.commitCount(worktree));
    }

      long growth = gitBytesAfterSecond - gitBytesAfterFirst;
      assertTrue(growth < 512 * 1024L, "Unexpected .git growth: " + growth + " bytes");
    }

    /**
     * Bukkit/Paper sibling worlds land under nested worktree paths that git init
     * does not create. Selected copy must still succeed (regression for rust-pruner
     * status 1).
     */
    @Test
    void multiSaveContainerBackupCreatesNestedDests() throws Exception {
      Path runDir = temp.resolve("server");
      Path world = runDir.resolve("world");
      Path nether = runDir.resolve("world_nether");
      Path worktree = temp.resolve("git-backup");
      Files.createDirectories(runDir);
      GitTestSupport.populateFakeWorld(world);
      GitTestSupport.populateFakeWorld(nether);

      assertTrue(
          GitTestSupport.runIncrementalBackup(
              runDir,
              Arrays.asList(world, nether),
              worktree,
              "multi-v1",
              "world"),
          "multi-container first backup should commit");

      assertTrue(Files.isRegularFile(worktree.resolve("world/level.dat")));
      assertTrue(Files.isRegularFile(worktree.resolve("world_nether/level.dat")));
      assertTrue(Files.isRegularFile(worktree.resolve("world/region/r.0.0.mca")));
      assertTrue(Files.isRegularFile(worktree.resolve("world_nether/region/r.0.0.mca")));
    }
}
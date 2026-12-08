package com.magicjinn.chronos.core.git;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.magicjinn.chronos.core.config.GitBackupTestConfig;
import com.magicjinn.chronos.core.config.ModConfig;

/** Repository-level git backup behavior (init, commit, tag, export, failure modes). */
final class GitBackupRepositoryTest {
  @TempDir Path temp;

  private ModConfig previousConfig;

  @BeforeEach
  void setUp() {
    previousConfig = GitBackupTestConfig.peek();
    GitTestSupport.installGitTestConfig(true);
  }

  @AfterEach
  void tearDown() {
    GitTestSupport.restoreConfig(previousConfig);
  }

  @Test
  void firstCommitCreatesTagAndExportMatchesSnapshot() throws Exception {
    Path worktree = temp.resolve("backup-repo");
    GitBackupRepository repo = new GitBackupRepository(worktree);
    repo.ensureInitialized();

    GitTestSupport.writeUtf8(worktree.resolve("level.dat"), "version-1");
    Files.createDirectories(worktree.resolve("region"));
    Files.write(
        worktree.resolve("region/r.0.0.mca"),
        GitTestSupport.mcaLikeHeader());

    String backupId = "testworld-2026-07-18_12-00-00.000";
    Map<String, String> expected = GitTestSupport.hashFileTree(worktree);
    String sha = repo.commitSnapshot(backupId, "Chronos backup " + backupId);
    assertFalse(sha.isEmpty());

    List<String> tags = repo.listBackupTagsNewestFirst();
    assertEquals(1, tags.size());
    assertEquals(GitBackupRepository.tagNameForBackupId(backupId), tags.get(0));

    Path restoreDir = temp.resolve("restored-v1");
    repo.exportTagTo(tags.get(0), restoreDir);
    GitTestSupport.assertTreesMatch(expected, GitTestSupport.hashFileTree(restoreDir));

    if (GitTestSupport.GitCli.isAvailable()) {
      assertEquals(1, GitTestSupport.GitCli.commitCount(worktree));
      GitTestSupport.GitCli.assertFsckClean(worktree);
      GitTestSupport.GitCli.assertCleanWorkingTree(worktree);
    }
  }

  @Test
  void noChangeBackupStillCreatesAllowEmptyCommit() throws Exception {
    Path worktree = temp.resolve("backup-repo");
    GitBackupRepository repo = new GitBackupRepository(worktree);
    repo.ensureInitialized();
    GitTestSupport.writeUtf8(worktree.resolve("level.dat"), "static");

    repo.commitSnapshot("backup-a", "first");
    long sizeAfterFirst = GitTestSupport.gitDirSizeBytes(worktree);

    repo.commitSnapshot("backup-b", "second");
    long sizeAfterSecond = GitTestSupport.gitDirSizeBytes(worktree);

    if (GitTestSupport.GitCli.isAvailable()) {
      // NativeGit uses `git commit --allow-empty` so scheduled backups always advance HEAD.
      assertEquals(2, GitTestSupport.GitCli.commitCount(worktree));
      Map<String, String> diff = GitTestSupport.GitCli.diffNameStatus(worktree, "HEAD~1");
      assertTrue(diff.isEmpty(), "No file changes expected between empty commits");
    }

    long growth = sizeAfterSecond - sizeAfterFirst;
    assertTrue(
        growth < 256 * 1024L,
        "Expected modest .git growth for empty commit, got " + growth + " bytes");
  }

  @Test
  void staleIndexLockFailsFastWithClearError() {
    Path worktree = temp.resolve("backup-repo");
    GitBackupRepository repo = new GitBackupRepository(worktree);
    assumeTrue(repo.usingNativeGit(), "index.lock recovery is exercised via native git");

    assertTimeoutPreemptively(
        Duration.ofSeconds(20),
        () -> {
          try {
            repo.ensureInitialized();
            GitTestSupport.writeUtf8(worktree.resolve("level.dat"), "x");
            repo.commitSnapshot("before-lock", "seed commit");
            Path lock = worktree.resolve(".git/index.lock");
            Files.createDirectories(lock.getParent());
            GitTestSupport.writeUtf8(lock, "stale lock from simulated crash");

            IOException ex =
                assertThrows(IOException.class, () -> repo.commitSnapshot("locked", "msg"));
            String message = ex.getMessage() == null ? "" : ex.getMessage().toLowerCase();
            assertTrue(
                message.contains("index.lock") || message.contains("git add"),
                "Expected clear git failure, got: " + ex.getMessage());
          } catch (IOException e) {
            throw new RuntimeException(e);
          }
        });
  }

  @Test
  void staleHeadLockFailsFastWithoutHanging() {
    Path worktree = temp.resolve("backup-repo");
    GitBackupRepository repo = new GitBackupRepository(worktree);
    assumeTrue(repo.usingNativeGit());

    assertTimeoutPreemptively(
        Duration.ofSeconds(20),
        () -> {
          try {
            repo.ensureInitialized();
            GitTestSupport.writeUtf8(worktree.resolve("level.dat"), "seed");
            repo.commitSnapshot("seed", "seed");
            Path lock = worktree.resolve(".git/refs/heads/main.lock");
            Files.createDirectories(lock.getParent());
            GitTestSupport.writeUtf8(lock, "stale");
            assertThrows(IOException.class, () -> repo.commitSnapshot("after-lock", "after"));
          } catch (IOException e) {
            throw new RuntimeException(e);
          }
        });
  }

  @Test
  void gitoxideBackendCommitsWhenNativeGitDisabled() throws Exception {
    GitTestSupport.installGitTestConfig(false);
    GitTestSupport.ensureRustPrunerLoaded();

    Path worktree = temp.resolve("gitoxide-repo");
    GitBackupRepository repo = new GitBackupRepository(worktree);
    assertFalse(repo.usingNativeGit());

    repo.ensureInitialized();
    GitTestSupport.writeUtf8(worktree.resolve("level.dat"), "gitoxide");
    String sha = repo.commitSnapshot("gitoxide-1", "via gitoxide");
    assertFalse(sha.isEmpty());
    assertEquals(1, repo.listBackupTagsNewestFirst().size());
  }

  @Test
  void recoversFromIncompleteGitDirMissingHead() throws Exception {
    Path worktree = temp.resolve("broken-repo");
    Path gitDir = worktree.resolve(".git");
    Files.createDirectories(gitDir.resolve("objects"));
    Files.createDirectories(gitDir.resolve("refs"));
    assertFalse(Files.exists(gitDir.resolve("HEAD")));

    GitBackupRepository repo = new GitBackupRepository(worktree);
    repo.ensureInitialized();
    assertTrue(Files.isRegularFile(gitDir.resolve("HEAD")));

    GitTestSupport.writeUtf8(worktree.resolve("level.dat"), "recovered");
    String sha = repo.commitSnapshot("recovered-1", "after repair");
    assertFalse(sha.isEmpty());
    assertEquals(1, repo.listBackupTagsNewestFirst().size());
  }

  @Test
  void handlesUnicodeAndSpacedFilenames() throws Exception {
    GitTestSupport.ensureRustPrunerLoaded();
    Path world = temp.resolve("world");
    Path worktree = temp.resolve("worktree");
    GitTestSupport.populateFakeWorld(world);
    GitTestSupport.writeBytes(
        world.resolve("spieler daten üñí.dat"),
        "unicode".getBytes(StandardCharsets.UTF_8));
    GitTestSupport.writeBytes(
        world.resolve("big/random blob.bin"),
        GitTestSupport.randomBytes(3 * 1024 * 1024));

    GitTestSupport.runIncrementalBackup(world, worktree, "backup-unicode", "testworld");
    Map<String, String> snapshot = GitTestSupport.hashFileTree(worktree);

    Path exportDir = temp.resolve("export-unicode");
    GitBackupEngine.exportSnapshot(
        worktree,
        GitBackupRepository.tagNameForBackupId("backup-unicode"),
        exportDir);
    GitTestSupport.assertTreesMatch(snapshot, GitTestSupport.hashFileTree(exportDir));
  }

  @Test
  void emptyWorldStillProducesBackupCommit() throws Exception {
    GitTestSupport.ensureRustPrunerLoaded();
    Path world = temp.resolve("empty-world");
    Files.createDirectories(world);
    Path worktree = temp.resolve("empty-worktree");

    GitTestSupport.runIncrementalBackup(world, worktree, "empty-backup", "empty");

    GitBackupRepository repo = new GitBackupRepository(worktree);
    List<String> tags = repo.listBackupTagsNewestFirst();
    assertEquals(1, tags.size());

    if (GitTestSupport.GitCli.isAvailable()) {
      assertEquals(1, GitTestSupport.GitCli.commitCount(worktree));
      GitTestSupport.GitCli.assertFsckClean(worktree);
    }
  }
}
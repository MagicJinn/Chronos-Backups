package com.magicjinn.chronos.core.config;

/** Test helper in the config package so git backup tests can swap {@link Config} safely. */
public final class GitBackupTestConfig {
  private GitBackupTestConfig() {}

  public static ModConfig peek() {
    return Config.peekForTests();
  }

  public static ModConfig installGitMode(boolean allowNativeGit) {
    ModConfig cfg = new ModConfig();
    cfg.compressionMethod = CompressionMethod.GIT;
    cfg.allowNativeGit = allowNativeGit;
    cfg.pruneChunks = false;
    cfg.pruneTimeRequirementSeconds = 0;
    cfg.pruneMaxWorkerThreads = 1;
    Config.restoreForTests(cfg);
    return cfg;
  }

  public static void restore(ModConfig previous) {
    Config.restoreForTests(previous);
  }
}
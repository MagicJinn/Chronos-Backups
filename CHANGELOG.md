# Changelog

This page documents the changes and fixes made in Chronos Backups, in reverse chronological order.

## 1.2.0

- Add `compressionMethod = "7z"` (also `"7zip"`) for LZMA2 `.7z` archives via rust-pruner / sevenz-turbo
- Add `compressionMethod = "git"` for incremental Git backups (space + speed). Prefers native `git` when available, otherwise uses bundled gitoxide. `maxStoredBackups` is not applied when in git mode.
- Add `allowNativeGit` config (default `true`) to forbid native git and force bundled gitoxide
- Pre-prune xxHash3 source manifest skips unchanged files before copy/prune for git-mode
- Add `/chronos list` to list created backups for the current world, or git tags when in git mode
- Add `/chronos export <tag>` for git-mode snapshots, exporting to `backups/exported/`, while keeping the live world untouched
- Zip/7z now skip already/poorly-compressed files (MCA, SST, and similar) instead of re-compressing them. About 7x faster packing, archives roughly 20–30% larger.

## 1.1.4

- Added a Chat Prefix config option (only works for 1.13 and above)
- Speedtest backups write under `backups/.speedtest` and are deleted when the session ends, so they no longer trim real backups or upload to the cloud
- Added live config reload.
- - Edits to `chronos.toml` are now reloaded after a few seconds
- - Added command `/chronos reload`, immediately reloading the config from disk
- - Added config option `autoReload`. If disabled, the config is not reloaded automatically.
- `maxStoredBackups` now accepts one number for both local and remote retention, or `"local, remote"` to set them separately

## 1.1.3

- Update 26.x to include 26.3
- Fix an issue where `.trash` would be included in backups

## 1.1.2

- Fix an issue where backup folder names could be resolved outside of the proper/target directory because of a lack of sanitization
- Fix "flushing world" message not logging if the flush finished before the next tick
- Fix an eternal freeze caused by chat messages being sent off the server thread

## 1.1.1

- Shortened the stack trace when a cloud sync fails
- Increased the cloud sync timeout from 20 seconds to 10 minutes, and improved the resumable upload logic
- Improved an issue where backups would hang if the server was tick-paused. Backups should now complete correctly more often
- Improve log formatting during backups so progress messages appear consistently in the server log
- Added support for Linux ARM64, and Windows ARM64

## 1.1.0

- Add Bukkit, Spigot, Paper, Purpur and Folia plugin support
- Improve world discovery to no longer rely on `level.dat` / dataversion
- Reduce main-thread blocking during world flush
- Fix speedtest failing to do a backup if the flush took longer than its duration
- Add optional Google Drive backup sync (enable in config, authorize via the URL printed in the console)
- - Add `shouldKeepLocalBackups` so uploads can leave or remove the local copy after a successful sync
- Changed `maxStoredBackups` to only delete Chronos-named backup files when trimming (manually placed files in the backup folder are left alone)
- Fixed a crash if a world name contained invalid characters (such as `:`)

## 1.0.1

- Fix backups blocking the main thread
- Fix set backup folder name not being respected

## 1.0.0

- Initial release for Forge, Fabric and NeoForge!

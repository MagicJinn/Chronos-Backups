use std::io;
use std::path::{Path, PathBuf};
use std::sync::Arc;

use crate::snapshot_7z::SevenZStreamSink;
use crate::snapshot_zip::ZipStreamSink;

/// Already-compressed / high-entropy payloads. Re-compressing these (Deflate or
/// LZMA2) burns CPU for little size win on Minecraft worlds.
pub fn prefer_store(path: &Path) -> bool {
    match path
        .extension()
        .and_then(|e| e.to_str())
        .map(|e| e.to_ascii_lowercase())
        .as_deref()
    {
        Some(
            "mca" | "mcc" | "sst" | "png" | "jpg" | "jpeg" | "webp" | "gif" | "zip" | "7z" | "jar"
            | "gz" | "tgz" | "bz2" | "xz" | "lz4" | "zst" | "ogg" | "mp3" | "flac",
        ) => true,
        _ => false,
    }
}

/// Common sink for streaming a pruned snapshot into zip or 7z.
pub trait SnapshotArchiveSink: Send + Sync {
    fn add_file_bytes(&self, abs_path: &Path, bytes: &[u8]) -> io::Result<()>;
    fn add_file_from_path(&self, abs_path: &Path) -> io::Result<()>;
    fn finish(&self) -> io::Result<()>;
}

impl SnapshotArchiveSink for ZipStreamSink {
    fn add_file_bytes(&self, abs_path: &Path, bytes: &[u8]) -> io::Result<()> {
        ZipStreamSink::add_file_bytes(self, abs_path, bytes)
    }

    fn add_file_from_path(&self, abs_path: &Path) -> io::Result<()> {
        ZipStreamSink::add_file_from_path(self, abs_path)
    }

    fn finish(&self) -> io::Result<()> {
        ZipStreamSink::finish(self)
    }
}

impl SnapshotArchiveSink for SevenZStreamSink {
    fn add_file_bytes(&self, abs_path: &Path, bytes: &[u8]) -> io::Result<()> {
        SevenZStreamSink::add_file_bytes(self, abs_path, bytes)
    }

    fn add_file_from_path(&self, abs_path: &Path) -> io::Result<()> {
        SevenZStreamSink::add_file_from_path(self, abs_path)
    }

    fn finish(&self) -> io::Result<()> {
        SevenZStreamSink::finish(self)
    }
}

pub fn create_zip_sink(
    world_root: PathBuf,
    zip_path: PathBuf,
) -> io::Result<Arc<dyn SnapshotArchiveSink>> {
    Ok(Arc::new(ZipStreamSink::create(world_root, zip_path)?))
}

pub fn create_sevenz_sink(
    world_root: PathBuf,
    sevenz_path: PathBuf,
) -> io::Result<Arc<dyn SnapshotArchiveSink>> {
    Ok(Arc::new(SevenZStreamSink::create(world_root, sevenz_path)?))
}

/// Adds every regular file still under the snapshot root to the archive.
pub fn append_remaining_snapshot_files(
    sink: &dyn SnapshotArchiveSink,
    world_root: &Path,
    poll_abort: &mut impl FnMut() -> bool,
) -> io::Result<()> {
    let mut seen: usize = 0;
    for entry in walkdir::WalkDir::new(world_root).follow_links(false) {
        if seen.is_multiple_of(256) && (*poll_abort)() {
            return Err(io::Error::new(
                io::ErrorKind::Interrupted,
                "backup archive aborted",
            ));
        }
        let entry = entry.map_err(|e| io::Error::new(io::ErrorKind::Other, e))?;
        if !entry.file_type().is_file() {
            continue;
        }
        sink.add_file_from_path(entry.path())?;
        seen = seen.saturating_add(1);
    }
    Ok(())
}

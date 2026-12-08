use sevenz_turbo::encoder_options::Lzma2Options;
use sevenz_turbo::{ArchiveEntry, ArchiveWriter, EncoderConfiguration, EncoderMethod};
use std::fs::File;
use std::io::{self, BufWriter, Cursor, Write};
use std::path::{Path, PathBuf};
use std::sync::Mutex;

use crate::snapshot_archive::prefer_store;

fn sz_to_io(err: sevenz_turbo::Error) -> io::Error {
    io::Error::new(io::ErrorKind::Other, err)
}

fn entry_name(world_root: &Path, file: &Path) -> io::Result<String> {
    let rel = file.strip_prefix(world_root).map_err(|_| {
        io::Error::new(
            io::ErrorKind::InvalidInput,
            format!(
                "path not under snapshot root: root={} file={}",
                world_root.display(),
                file.display()
            ),
        )
    })?;
    let s = rel.to_string_lossy().replace('\\', "/");
    if s.is_empty() || s == "." {
        return Err(io::Error::new(
            io::ErrorKind::InvalidInput,
            "empty 7z entry name",
        ));
    }
    Ok(s)
}

fn build_lzma2_methods() -> Vec<EncoderConfiguration> {
    // Level 5 matches sevenz-turbo's default preset. Multi-thread remaining
    // compressible files while blacklisted types stay on COPY via prefer_store.
    let threads = std::thread::available_parallelism()
        .map(|n| n.get() as u32)
        .unwrap_or(4)
        .clamp(2, 16);
    // Dict at level 5 is 32 MiB. Chunk at least that large so MT can split big files.
    let chunk = 32u64 << 20;
    vec![Lzma2Options::from_level_mt(5, threads, chunk).into()]
}

fn build_store_methods() -> Vec<EncoderConfiguration> {
    vec![EncoderConfiguration::new(EncoderMethod::COPY)]
}

/// Serialized 7z writer shared between prune workers and the remainder walk.
pub struct SevenZStreamSink {
    world_root: PathBuf,
    writer: Mutex<Option<ArchiveWriter<BufWriter<File>>>>,
    lzma2_methods: Vec<EncoderConfiguration>,
    store_methods: Vec<EncoderConfiguration>,
}

impl SevenZStreamSink {
    pub fn create(world_root: PathBuf, sevenz_path: PathBuf) -> io::Result<Self> {
        let lzma2_methods = build_lzma2_methods();
        let store_methods = build_store_methods();
        let file = File::create(&sevenz_path)?;
        let mut archive = ArchiveWriter::new(BufWriter::new(file)).map_err(sz_to_io)?;
        archive.set_encrypt_header(false);
        archive.set_content_methods(lzma2_methods.clone());
        Ok(Self {
            world_root,
            writer: Mutex::new(Some(archive)),
            lzma2_methods,
            store_methods,
        })
    }

    fn methods_for(&self, path: &Path) -> Vec<EncoderConfiguration> {
        if prefer_store(path) {
            self.store_methods.clone()
        } else {
            self.lzma2_methods.clone()
        }
    }

    pub fn add_file_bytes(&self, abs_path: &Path, bytes: &[u8]) -> io::Result<()> {
        let name = entry_name(&self.world_root, abs_path)?;
        let mut entry = ArchiveEntry::new_file(&name);
        entry.size = bytes.len() as u64;
        let methods = self.methods_for(abs_path);

        let mut guard = self.writer.lock().map_err(|e| {
            io::Error::new(io::ErrorKind::Other, format!("7z mutex poisoned: {e}"))
        })?;
        let archive = guard
            .as_mut()
            .ok_or_else(|| io::Error::new(io::ErrorKind::Other, "7z archive already finished"))?;

        archive.set_content_methods(methods);
        archive
            .push_archive_entry(entry, Some(Cursor::new(bytes)))
            .map_err(sz_to_io)?;
        Ok(())
    }

    pub fn add_file_from_path(&self, abs_path: &Path) -> io::Result<()> {
        let name = entry_name(&self.world_root, abs_path)?;
        let entry = ArchiveEntry::from_path(abs_path, name);
        let file = File::open(abs_path)?;
        let methods = self.methods_for(abs_path);

        let mut guard = self.writer.lock().map_err(|e| {
            io::Error::new(io::ErrorKind::Other, format!("7z mutex poisoned: {e}"))
        })?;
        let archive = guard
            .as_mut()
            .ok_or_else(|| io::Error::new(io::ErrorKind::Other, "7z archive already finished"))?;

        archive.set_content_methods(methods);
        archive
            .push_archive_entry(entry, Some(file))
            .map_err(sz_to_io)?;
        Ok(())
    }

    pub fn finish(&self) -> io::Result<()> {
        let mut guard = self.writer.lock().map_err(|e| {
            io::Error::new(io::ErrorKind::Other, format!("7z mutex poisoned: {e}"))
        })?;
        if let Some(archive) = guard.take() {
            // finish() yields the inner writer. sevenz-turbo maps its Error into io::Error here.
            let mut buf = archive.finish().map_err(|e| io::Error::new(io::ErrorKind::Other, e))?;
            buf.flush()?;
        }
        Ok(())
    }
}

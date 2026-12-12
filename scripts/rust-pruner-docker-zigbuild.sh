#!/usr/bin/env bash
# Builds rust-pruner inside the Rust Docker image via cargo-zigbuild.
# Usage: rust-pruner-docker-zigbuild.sh <zig-target>
# Example: rust-pruner-docker-zigbuild.sh x86_64-unknown-linux-gnu.2.17
#          rust-pruner-docker-zigbuild.sh x86_64-unknown-linux-musl
set -euo pipefail

ZIG_TARGET="${1:?zig target required (e.g. x86_64-unknown-linux-gnu.2.17)}"
ZIG_VER=0.13.0
ZIG_DIR="/tmp/zig-${ZIG_VER}"

# cargo-zigbuild accepts gnu.glibcMax. rustup wants the bare triple.
if [[ "$ZIG_TARGET" =~ ^(.*-unknown-linux-gnu)\.[0-9]+\.[0-9]+$ ]]; then
  RUSTUP_TARGET="${BASH_REMATCH[1]}"
else
  RUSTUP_TARGET="$ZIG_TARGET"
fi

if [ ! -x "${ZIG_DIR}/zig" ]; then
  echo "[chronos] Downloading Zig ${ZIG_VER} to container /tmp..."
  mkdir -p "${ZIG_DIR}"
  curl -fsSL "https://ziglang.org/download/${ZIG_VER}/zig-linux-x86_64-${ZIG_VER}.tar.xz" \
    | tar -xJ -C "${ZIG_DIR}" --strip-components=1
else
  echo "[chronos] Reusing cached Zig in container /tmp"
fi

export PATH="${ZIG_DIR}:/usr/local/cargo/bin:${PATH}"
echo "[chronos] Ensuring Rust nightly..."
rustup toolchain install nightly --profile minimal
echo "[chronos] Ensuring Rust target ${RUSTUP_TARGET}..."
rustup target add "${RUSTUP_TARGET}" --toolchain nightly
if ! command -v cargo-zigbuild >/dev/null 2>&1; then
  echo "[chronos] Installing cargo-zigbuild..."
  cargo +nightly install cargo-zigbuild --locked
else
  echo "[chronos] Reusing cached cargo-zigbuild"
fi

echo "[chronos] Building rust-pruner for ${ZIG_TARGET}..."
cd /workspace/core/native/rust-pruner
cargo +nightly zigbuild --release --target "${ZIG_TARGET}"
echo "[chronos] rust-pruner build finished"

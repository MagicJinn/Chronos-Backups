#!/usr/bin/env bash
# Builds rust-pruner inside the Rust Docker image with plain cargo.
# Usage: rust-pruner-docker-cargo.sh <rust-target-triple>
set -euo pipefail

RUST_TARGET="${1:?rust target triple required}"

echo "[chronos] Ensuring Rust nightly..."
rustup toolchain install nightly --profile minimal
rustup target add "${RUST_TARGET}" --toolchain nightly 2>/dev/null || true
echo "[chronos] Building rust-pruner for ${RUST_TARGET}..."
cd /workspace/core/native/rust-pruner
cargo +nightly build --release --target "${RUST_TARGET}"
echo "[chronos] rust-pruner build finished"

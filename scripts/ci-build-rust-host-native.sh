#!/usr/bin/env bash
# CI helper: build host rust-pruner (plus musl on ubuntu-latest via zig) and stage
# JNI libs under build/rust-pruner-ci-artifacts/<triple>/release/ for upload.
# Usage: ci-build-rust-host-native.sh <matrix-os>
set -euo pipefail

MATRIX_OS="${1:?matrix os label required (e.g. ubuntu-latest)}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

GRADLE=(./gradlew buildRust --no-daemon)
if [[ "$MATRIX_OS" == "ubuntu-latest" ]]; then
  # Both musl arches zig-cross from x86. aarch64 needs the zig errata-flag filter.
  GRADLE+=(-PchronosRustExtraTargets=linux-musl-x86_64,linux-musl-aarch64)
fi
echo "[chronos] ${GRADLE[*]}"
"${GRADLE[@]}"

OUT=build/rust-pruner-ci-artifacts
rm -rf "$OUT"
mkdir -p "$OUT"
shopt -s nullglob
for release_dir in core/native/rust-pruner/target/*/release; do
  triple="$(basename "$(dirname "$release_dir")")"
  for lib in \
    "$release_dir"/librust_pruner.so \
    "$release_dir"/librust_pruner.dylib \
    "$release_dir"/rust_pruner.dll
  do
    if [[ -f "$lib" ]]; then
      mkdir -p "$OUT/$triple/release"
      cp -v "$lib" "$OUT/$triple/release/"
    fi
  done
done

echo "[chronos] Collected:"
find "$OUT" -type f | sort

if [[ "$MATRIX_OS" == "ubuntu-latest" ]]; then
  test -f "$OUT/x86_64-unknown-linux-musl/release/librust_pruner.so"
  test -f "$OUT/aarch64-unknown-linux-musl/release/librust_pruner.so"
fi

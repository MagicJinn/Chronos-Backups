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

# Find final JNI libs anywhere under target/ (covers triple and triple.glibcMax).
while IFS= read -r -d '' lib; do
  rel="${lib#core/native/rust-pruner/target/}"
  mkdir -p "$OUT/$(dirname "$rel")"
  cp -v "$lib" "$OUT/$rel"
done < <(find core/native/rust-pruner/target -type f \( \
  -name 'librust_pruner.so' -o \
  -name 'librust_pruner.dylib' -o \
  -name 'rust_pruner.dll' \
\) -print0)

echo "[chronos] Collected:"
find "$OUT" -type f | sort

if [[ "$MATRIX_OS" == "ubuntu-latest" ]]; then
  if ! find "$OUT" -type f -path '*/x86_64-unknown-linux-musl/release/librust_pruner.so' | grep -q .; then
    echo "[chronos] ERROR: missing musl x86_64 librust_pruner.so" >&2
    echo "[chronos] target tree (.so files):" >&2
    find core/native/rust-pruner/target -name '*.so' 2>/dev/null | sort >&2 || true
    exit 1
  fi
  if ! find "$OUT" -type f -path '*/aarch64-unknown-linux-musl/release/librust_pruner.so' | grep -q .; then
    echo "[chronos] ERROR: missing musl aarch64 librust_pruner.so" >&2
    echo "[chronos] target tree (.so files):" >&2
    find core/native/rust-pruner/target -name '*.so' 2>/dev/null | sort >&2 || true
    exit 1
  fi
fi

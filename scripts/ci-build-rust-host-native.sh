#!/usr/bin/env bash
# CI helper: build host rust-pruner (plus same-arch musl on Ubuntu) and stage
# JNI libs under build/rust-pruner-ci-artifacts/<triple>/release/ for upload.
# Usage: ci-build-rust-host-native.sh <matrix-os>
set -euo pipefail

MATRIX_OS="${1:?matrix os label required (e.g. ubuntu-latest)}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

GRADLE=(./gradlew buildRust --no-daemon)
REQUIRE_MUSL_ARCH=""

case "$MATRIX_OS" in
  ubuntu-latest)
    sudo apt-get update -qq
    sudo DEBIAN_FRONTEND=noninteractive apt-get install -y -qq musl-tools
    GRADLE+=(-PchronosRustExtraTargets=linux-musl-x86_64)
    REQUIRE_MUSL_ARCH=x86_64
    ;;
  ubuntu-24.04-arm)
    sudo apt-get update -qq
    sudo DEBIAN_FRONTEND=noninteractive apt-get install -y -qq musl-tools
    GRADLE+=(-PchronosRustExtraTargets=linux-musl-aarch64)
    REQUIRE_MUSL_ARCH=aarch64
    ;;
esac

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

if [[ -n "$REQUIRE_MUSL_ARCH" ]]; then
  test -f "$OUT/${REQUIRE_MUSL_ARCH}-unknown-linux-musl/release/librust_pruner.so"
fi

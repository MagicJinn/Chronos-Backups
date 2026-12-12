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

if [ ! -x "${ZIG_DIR}/zig" ] && [ ! -x "${ZIG_DIR}/zig-real" ]; then
  echo "[chronos] Downloading Zig ${ZIG_VER} to container /tmp..."
  mkdir -p "${ZIG_DIR}"
  curl -fsSL "https://ziglang.org/download/${ZIG_VER}/zig-linux-x86_64-${ZIG_VER}.tar.xz" \
    | tar -xJ -C "${ZIG_DIR}" --strip-components=1
else
  echo "[chronos] Reusing cached Zig in container /tmp"
fi

# rustc passes Cortex-A53 errata flags that zig cc rejects. Drop them.
if [ -x "${ZIG_DIR}/zig" ] && [ ! -x "${ZIG_DIR}/zig-real" ]; then
  mv "${ZIG_DIR}/zig" "${ZIG_DIR}/zig-real"
fi
cat > "${ZIG_DIR}/zig" <<'WRAP'
#!/usr/bin/env bash
args=()
for a in "$@"; do
  case "$a" in
    -mfix-cortex-a53-843419|-Wl,--fix-cortex-a53-843419|--fix-cortex-a53-843419) continue ;;
    *) args+=("$a") ;;
  esac
done
exec "$(dirname "$0")/zig-real" "${args[@]}"
WRAP
chmod +x "${ZIG_DIR}/zig"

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

# Default musl is +crt-static, which does not emit a usable JNI cdylib (.so).
# Dynamic musl is required so librust_pruner.so actually appears under release/.
if [[ "$RUSTUP_TARGET" == *-linux-musl ]]; then
  export RUSTFLAGS="${RUSTFLAGS:+$RUSTFLAGS }-C target-feature=-crt-static"
  echo "[chronos] musl cdylib: RUSTFLAGS=${RUSTFLAGS}"
fi

echo "[chronos] Building rust-pruner for ${ZIG_TARGET}..."
cd /workspace/core/native/rust-pruner
cargo +nightly zigbuild --release --target "${ZIG_TARGET}"

# Prefer zig's glibcMax output dir when present, else the bare triple.
LIB_NAME=librust_pruner.so
LIB=""
for candidate in \
  "target/${ZIG_TARGET}/release/${LIB_NAME}" \
  "target/${RUSTUP_TARGET}/release/${LIB_NAME}"
do
  if [[ -f "$candidate" ]]; then
    LIB="$candidate"
    break
  fi
done
if [[ -z "$LIB" ]]; then
  echo "[chronos] ERROR: ${LIB_NAME} missing after zigbuild ${ZIG_TARGET}" >&2
  echo "[chronos] release dirs:" >&2
  find target -type d -name release 2>/dev/null | sort >&2 || true
  find target -name "${LIB_NAME}" 2>/dev/null | sort >&2 || true
  exit 1
fi
echo "[chronos] rust-pruner build finished (${LIB})"

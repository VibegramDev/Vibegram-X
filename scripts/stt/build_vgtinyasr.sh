#!/usr/bin/env bash
# --host: desktop JNI; otherwise arm64-v8a or TINYASR_ABI=x86_64.
set -euo pipefail
PIN=5144cc9dc6251fc6f451d59f3431e1664ab07fc3
SHA=ee5b9893495f4f31fc2c39d287c63433fae41e010a091a160c45b8f143812118
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
WORK="${TINYASR_WORK:-${TMPDIR:-/tmp}/vgtinyasr-build}"
mkdir -p "$WORK"
sha256 () { if command -v sha256sum >/dev/null; then sha256sum "$1" | cut -d ' ' -f 1; else shasum -a 256 "$1" | cut -d ' ' -f 1; fi; }
source_archive () {
  local repo="$1" pin="$2" hash="$3" file="$WORK/$1-$2.tar.gz"
  if [ ! -f "$file" ] || [ "$(sha256 "$file")" != "$hash" ]; then
    curl -fL --retry 3 "https://codeload.github.com/dkaraush/$repo/tar.gz/$pin" -o "$file"
  fi
  [ "$(sha256 "$file")" = "$hash" ] || { echo "$repo archive checksum mismatch" >&2; exit 1; }
  if [ ! -f "$WORK/$repo-$pin/Cargo.toml" ]; then tar -xzf "$file" -C "$WORK"; fi
}
source_archive tinyasr "$PIN" "$SHA"
SOURCE="$WORK/tinyasr-$PIN"
# Reserve the final frame before copying PCM. Otherwise resize can double a 20-minute buffer.
python3 - "$SOURCE/src/file.rs" <<'PY'
from pathlib import Path
import sys
path = Path(sys.argv[1])
text = path.read_text()
old = 'let mut a = audio.to_vec();'
new = '''let mut a = Vec::with_capacity(audio.len().div_ceil(FR as usize) * FR as usize);
        a.extend_from_slice(audio);'''
if text.count(old) == 1:
    path.write_text(text.replace(old, new))
elif text.count(new) != 1:
    sys.exit('TinyASR: unexpected PCM allocation')
PY
export PATH="$HOME/.cargo/bin:$PATH"
export CARGO_TARGET_DIR="$WORK/target"
export RUSTFLAGS="--remap-path-prefix=$WORK=/tinyasr --remap-path-prefix=$HOME=~ -C relocation-model=pic"
if [ "${1:-}" = --host ]; then
  cargo build --manifest-path "$SOURCE/Cargo.toml" --release --features c-api --offline
  mkdir -p "$WORK/host"
  c++ -std=c++17 -O3 -fPIC -shared -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" -I"$SOURCE/include" \
    "$ROOT/app/jni/vgtinyasr/vgtinyasr.cpp" "$CARGO_TARGET_DIR/release/libtinyasr.a" \
    -Wl,--exclude-libs,ALL -lz -ldl -lpthread -lm -o "$WORK/host/libvgtinyasr.so"
  exit 0
fi
ABI="${TINYASR_ABI:-arm64-v8a}"
case "$ABI" in arm64-v8a) TARGET=aarch64-linux-android; CLANG=aarch64-linux-android ;; x86_64) TARGET=x86_64-linux-android; CLANG=x86_64-linux-android ;; *) echo "Unsupported ABI $ABI" >&2; exit 1 ;; esac
NDK_VERSION="$(python3 -c 'from pathlib import Path;import sys;print(next(l.split("=",1)[1] for l in Path(sys.argv[1]).read_text().splitlines() if l.startswith("version.ndk_primary=")))' "$ROOT/version.properties")"
NDK="${ANDROID_NDK_HOME:-${ANDROID_HOME:-$HOME/Android/Sdk}/ndk/$NDK_VERSION}"
BIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
CC="$BIN/${CLANG}21-clang"
CXX="$BIN/${CLANG}21-clang++"
export "CARGO_TARGET_$(echo "$TARGET" | tr '[:lower:]-' '[:upper:]_')_LINKER=$CC"
cargo build --manifest-path "$SOURCE/Cargo.toml" --release --features c-api --target "$TARGET" --offline
OUT="${TINYASR_OUT:-$ROOT/app/src/main/jniLibs/$ABI}"
mkdir -p "$OUT"
"$CXX" -std=c++17 -O3 -fPIC -shared -static-libstdc++ -ffile-prefix-map="$ROOT"=/vibegram -I"$SOURCE/include" \
  "$ROOT/app/jni/vgtinyasr/vgtinyasr.cpp" "$CARGO_TARGET_DIR/$TARGET/release/libtinyasr.a" \
  -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384 -lz -ldl -lm -o "$OUT/libvgtinyasr.so"
"$BIN/llvm-strip" --strip-all "$OUT/libvgtinyasr.so"
echo "$OUT/libvgtinyasr.so"

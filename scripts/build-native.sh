#!/usr/bin/env bash
# Build libghostty-vt from the verified pinned sources and stage it in
# native-build/<classifier>/, where the ghostty-vt-natives module picks it up.
#
#   scripts/build-native.sh                                  # host platform
#   TARGET_CLASSIFIER=linux-x86_64 scripts/build-native.sh   # cross-compile (build only: the
#                                                            # result must still be tested on that OS;
#                                                            # stage it elsewhere with STAGE_DIR=...)
#   scripts/build-native.sh -Doptimize=Debug                 # replace the default optimize/strip/cpu flags
#
# Tarball mode (default) builds fully offline: --system points Zig at the verified dependency
# tarball and a fresh, empty ZIG_GLOBAL_CACHE_DIR proves nothing else was used (upstream:
# PACKAGING-LIBGHOSTTY.md). Git mode (GHOSTTY_SOURCE_MODE=git) uses -Demit-lib-vt and lets Zig
# fetch dependencies. Nothing is ever downloaded at Java runtime.
#
# Requires Zig (zig.version in third_party/ghostty.properties). Set ZIG=/path/to/zig to override.
source "$(dirname "$0")/common.sh"
require_src

ZIG="${ZIG:-}"
# Prefer the verified Zig from scripts/install-zig.sh, then PATH, then mise.
[[ -z "$ZIG" && -x "$ROOT/.tools/zig-$(prop zig.version)/zig" ]] && ZIG="$ROOT/.tools/zig-$(prop zig.version)/zig"
[[ -z "$ZIG" ]] && ZIG="$(command -v zig || true)"
if [[ -z "$ZIG" ]] && command -v mise >/dev/null 2>&1; then
  ZIG="$(mise where "zig@$(prop zig.version)" 2>/dev/null)/zig" || true
fi
if [[ -z "$ZIG" || ! -x "$ZIG" ]]; then
  echo "zig not found. Run scripts/install-zig.sh (downloads + verifies Zig $(prop zig.version)) or set ZIG." >&2
  exit 1
fi
echo "Using zig $("$ZIG" version) at $ZIG"

# Defaults for distributable binaries:
#   ReleaseFast    upstream's recommended distribution mode
#   strip          drops the debug map (absolute paths + archive mtimes) => bit-reproducible
#   cpu=baseline   no host-specific CPU features (otherwise the binary only runs on CPUs like the build host)
OPT_ARGS=("$@")
if [[ ${#OPT_ARGS[@]} -eq 0 ]]; then OPT_ARGS=(-Doptimize=ReleaseFast -Dstrip=true -Dcpu=baseline); fi

CLASSIFIER="${TARGET_CLASSIFIER:-$(platform_classifier)}"
# Minimum glibc for Linux binaries. Without an explicit target, a native Linux build links
# against the *build host's* glibc (e.g. 2.36+ on Ubuntu 24.04) and won't load on older distros.
GLIBC="$(prop linux.glibc.min)"
case "$CLASSIFIER" in
  osx-aarch64) ZTARGET=aarch64-macos; LIB=libghostty-vt.dylib ;;
  osx-x86_64) ZTARGET=x86_64-macos; LIB=libghostty-vt.dylib ;;
  linux-x86_64) ZTARGET=x86_64-linux-gnu.$GLIBC; LIB=libghostty-vt.so ;;
  linux-aarch64) ZTARGET=aarch64-linux-gnu.$GLIBC; LIB=libghostty-vt.so ;;
  windows-x86_64|windows-aarch64) ZTARGET=${CLASSIFIER#windows-}-windows-gnu; LIB=ghostty-vt.dll ;;
  *) echo "unknown classifier $CLASSIFIER" >&2; exit 1 ;;
esac
# Linux: always pin the target (glibc floor), even for native builds. Others: only when crossing.
if [[ "$CLASSIFIER" == linux-* || "$CLASSIFIER" != "$(platform_classifier)" ]]; then
  OPT_ARGS+=("-Dtarget=$ZTARGET")
fi

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
PREFIX="$WORK/out"
BUILD_ARGS=(--prefix "$PREFIX")
if [[ "$GHOSTTY_SOURCE_MODE" == "git" ]]; then
  BUILD_ARGS+=(-Demit-lib-vt)
  ZCACHE="${ZIG_GLOBAL_CACHE_DIR:-}"
else
  BUILD_ARGS+=(--system "$GHOSTTY_DEPS")
  ZCACHE="$WORK/zig-global-cache"      # must be new and empty (see PACKAGING-LIBGHOSTTY.md)
  rm -rf "$GHOSTTY_SRC/.zig-cache"     # local cache too, so every build starts clean
fi

echo "zig build ${BUILD_ARGS[*]} ${OPT_ARGS[*]}"
(cd "$GHOSTTY_SRC" && env ${ZCACHE:+ZIG_GLOBAL_CACHE_DIR="$ZCACHE"} "$ZIG" build "${BUILD_ARGS[@]}" "${OPT_ARGS[@]}")

OUT="${STAGE_DIR:-$ROOT/native-build}/$CLASSIFIER"
mkdir -p "$OUT"
src="$PREFIX/lib/$LIB"
[[ -e "$src" ]] || src="$PREFIX/bin/$LIB"
[[ -e "$src" ]] || { echo "built library $LIB not found under $PREFIX" >&2; exit 1; }
cp -L "$src" "$OUT/$LIB"
chmod 0755 "$OUT/$LIB"
SHA="$(sha256_of "$OUT/$LIB")"
echo "$SHA  $LIB" > "$OUT/$LIB.sha256"
cat > "$OUT/ghostty-vt-native.properties" <<PROPS
classifier=$CLASSIFIER
library=$LIB
sha256=$SHA
ghostty.vt.version=$GHOSTTY_VERSION
ghostty.source=$(source_description)
ghostty.tag=$GHOSTTY_TAG
ghostty.commit=$GHOSTTY_COMMIT
zig.version=$("$ZIG" version)
build.args=$(echo "${BUILD_ARGS[*]} ${OPT_ARGS[*]}" | sed -e "s|$PREFIX|<tmp>|g" -e "s|$ROOT/||g")
PROPS
cp -R "$ROOT/third_party/libghostty-vt/." "$OUT/"
echo "Staged $OUT/$LIB (sha256 $SHA)"

#!/usr/bin/env bash
# Build libghostty-vt from the pinned source for the host platform and stage it in
# native-build/<classifier>/ where the ghostty-vt-natives module picks it up.
#
# Requires Zig (see zig.version in third_party/ghostty.properties). Set ZIG=/path/to/zig
# to override. The Zig build fetches its own pinned dependencies at *build* time;
# nothing is ever downloaded at Java runtime.
#
#   scripts/build-native.sh [-Doptimize=ReleaseFast] [extra zig build args]
#   TARGET_CLASSIFIER=linux-x86_64 scripts/build-native.sh   # cross-compile (build only; the
#                                                            # result must still be tested on that OS)
source "$(dirname "$0")/common.sh"
require_src

ZIG="${ZIG:-$(command -v zig || true)}"
if [[ -z "$ZIG" ]] && command -v mise >/dev/null 2>&1; then
  ZIG="$(mise where "zig@$(prop zig.version)" 2>/dev/null)/zig" || true
fi
if [[ -z "$ZIG" || ! -x "$ZIG" ]]; then
  echo "zig not found. Install Zig $(prop zig.version) (e.g. 'mise install zig@$(prop zig.version)') or set ZIG." >&2
  exit 1
fi
echo "Using zig $("$ZIG" version) at $ZIG"

OPT_ARGS=("$@")
# -Dstrip=true drops the debug map (absolute paths + archive mtimes) so builds are bit-reproducible.
if [[ ${#OPT_ARGS[@]} -eq 0 ]]; then OPT_ARGS=(-Doptimize=ReleaseFast -Dstrip=true); fi

CLASSIFIER="${TARGET_CLASSIFIER:-$(platform_classifier)}"
case "$CLASSIFIER" in
  osx-aarch64) ZTARGET=aarch64-macos; LIB=libghostty-vt.dylib ;;
  osx-x86_64) ZTARGET=x86_64-macos; LIB=libghostty-vt.dylib ;;
  linux-x86_64) ZTARGET=x86_64-linux-gnu; LIB=libghostty-vt.so ;;
  linux-aarch64) ZTARGET=aarch64-linux-gnu; LIB=libghostty-vt.so ;;
  windows-x86_64) ZTARGET=x86_64-windows-gnu; LIB=ghostty-vt.dll ;;
  *) echo "unknown classifier $CLASSIFIER" >&2; exit 1 ;;
esac
if [[ "$CLASSIFIER" != "$(platform_classifier)" ]]; then
  OPT_ARGS+=("-Dtarget=$ZTARGET")
  # Separate prefix so a cross build never overwrites the host build.
  OPT_ARGS+=(--prefix "zig-out-$CLASSIFIER")
  PREFIX="zig-out-$CLASSIFIER"
else
  PREFIX="zig-out"
fi

(cd "$GHOSTTY_SRC" && "$ZIG" build -Demit-lib-vt "${OPT_ARGS[@]}")

OUT="$ROOT/native-build/$CLASSIFIER"
mkdir -p "$OUT"
src="$GHOSTTY_SRC/$PREFIX/lib/$LIB"
[[ -e "$src" ]] || src="$GHOSTTY_SRC/$PREFIX/bin/$LIB"
[[ -e "$src" ]] || { echo "built library $LIB not found in zig-out" >&2; exit 1; }
cp -L "$src" "$OUT/$LIB"
chmod 0755 "$OUT/$LIB"
SHA="$(sha256_of "$OUT/$LIB")"
echo "$SHA  $LIB" > "$OUT/$LIB.sha256"
cat > "$OUT/ghostty-vt-native.properties" <<PROPS
classifier=$CLASSIFIER
library=$LIB
sha256=$SHA
ghostty.commit=$GHOSTTY_COMMIT
ghostty.tag=$GHOSTTY_TAG
ghostty.vt.version=$(prop ghostty.vt.version)
zig.version=$("$ZIG" version)
build.args=-Demit-lib-vt ${OPT_ARGS[*]}
PROPS
echo "Staged $OUT/$LIB (sha256 $SHA)"

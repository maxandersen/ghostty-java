#!/usr/bin/env bash
# Assemble the six tested CI artifacts, without rebuilding the libraries.
# shellcheck source=scripts/common.sh
source "$(dirname "$0")/common.sh"
require_src
notices="$ROOT/third_party/libghostty-vt"
cmp "$notices/LICENSE" "$GHOSTTY_SRC/LICENSE"
cmp "$notices/libghostty-vt-third-party.json" "$GHOSTTY_SRC/deps/libghostty-vt-third-party.json"
out="$ROOT/native-release"
mkdir "$out"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
cp -R "$notices/." "$work/"
mkdir -p "$work/include/ghostty"
cp -R "$GHOSTTY_SRC/include/ghostty/"{vt.h,vt} "$work/include/ghostty/"
for target in {linux,osx,windows}-{x86_64,aarch64}; do
  case $target in
    linux-*) lib=libghostty-vt.so ;;
    osx-*) lib=libghostty-vt.dylib ;;
    windows-*) lib=ghostty-vt.dll ;;
  esac
  src="$ROOT/artifacts/natives-$target"
  info="$src/ghostty-vt-native.properties"
  hash=$(sha256_of "$src/$lib")
  for field in "classifier=$target" "library=$lib" "sha256=$hash" "ghostty.vt.version=$GHOSTTY_VERSION" \
      "ghostty.commit=$GHOSTTY_COMMIT" "zig.version=$(prop zig.version)"; do
    grep -Fxq "$field" "$info" || { echo "Missing $field in $info" >&2; exit 1; }
  done
  mkdir "$work/lib"
  cp "$src/$lib" "$src/$lib.sha256" "$work/lib/"
  cp "$info" "$work/"
  (cd "$work/lib" && sha256sum -c "$lib.sha256")
  (cd "$work" && zip -qXr "$out/libghostty-vt-$GHOSTTY_VERSION-$target.zip" .)
  rm -r "${work:?}/lib"
done
(cd "$out" && sha256sum -- *.zip > SHA256SUMS)

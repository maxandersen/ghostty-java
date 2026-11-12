#!/usr/bin/env bash
# Download the pinned Zig into .tools/zig-<version>/ and print the path of the zig binary.
# Verifies the pinned SHA-256 and, if minisign is installed, the Zig team's signature
# (REQUIRE_SIGNATURE=1 makes the signature mandatory). Used by CI instead of a setup action;
# works locally too:  ZIG=$(scripts/install-zig.sh) scripts/build-native.sh
source "$(dirname "$0")/common.sh"

VERSION="$(prop zig.version)"
case "$(uname -s)-$(uname -m)" in
  Darwin-arm64) KEY=aarch64-macos ;;
  Darwin-x86_64) KEY=x86_64-macos ;;
  Linux-x86_64) KEY=x86_64-linux ;;
  Linux-aarch64) KEY=aarch64-linux ;;
  *) echo "no pinned Zig for $(uname -s)-$(uname -m)" >&2; exit 1 ;;
esac
URL="$(prop "zig.url.$KEY")"
SHA="$(prop "zig.sha256.$KEY")"
DEST="$ROOT/.tools/zig-$VERSION"
ZIG_BIN="$DEST/zig"

if [[ -x "$ZIG_BIN" && "$("$ZIG_BIN" version)" == "$VERSION" ]]; then
  echo "$ZIG_BIN"; exit 0
fi

WORK="$(mktemp -d)"; trap 'rm -rf "$WORK"' EXIT
FILE="$WORK/$(basename "$URL")"
curl -fsSL --retry 3 -o "$FILE" "$URL"
actual="$(sha256_of "$FILE")"
if [[ "$actual" != "$SHA" ]]; then
  echo "CHECKSUM MISMATCH for $URL: expected $SHA, got $actual" >&2; exit 1
fi
echo "OK sha256 $(basename "$URL")" >&2
if command -v minisign >/dev/null 2>&1; then
  curl -fsSL --retry 3 -o "$FILE.minisig" "$URL.minisig"
  minisign -Vq -P "$(prop zig.minisign.pubkey)" -m "$FILE" -x "$FILE.minisig" \
    || { echo "SIGNATURE CHECK FAILED for $URL" >&2; exit 1; }
  echo "OK minisign $(basename "$URL")" >&2
elif [[ "${REQUIRE_SIGNATURE:-0}" == "1" ]]; then
  echo "REQUIRE_SIGNATURE=1 but minisign is not installed" >&2; exit 1
fi

rm -rf "$DEST"; mkdir -p "$DEST"
tar -xJf "$FILE" -C "$DEST" --strip-components=1
[[ "$("$ZIG_BIN" version)" == "$VERSION" ]] || { echo "installed zig reports $("$ZIG_BIN" version)" >&2; exit 1; }
echo "$ZIG_BIN"

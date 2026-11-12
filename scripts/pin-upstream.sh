#!/usr/bin/env bash
# Fetch and verify the pinned libghostty-vt sources.
#
# Default (tarball mode): download the release source + dependency tarballs from
# release.files.ghostty.org, check them against the SHA-256 pinned in
# third_party/ghostty.properties, check the release's minisign signatures (if `minisign` is
# installed; REQUIRE_SIGNATURE=1 makes that mandatory), and unpack them into .ghostty-dist/.
#
# GHOSTTY_SOURCE_MODE=git: clone ghostty.repo at ghostty.commit into .ghostty-src/ instead.
#
#   scripts/pin-upstream.sh            # fetch + verify
#   scripts/pin-upstream.sh --print    # print pin info
source "$(dirname "$0")/common.sh"

if [[ "${1:-}" == "--print" ]]; then
  echo "mode=$GHOSTTY_SOURCE_MODE version=$GHOSTTY_VERSION src=$GHOSTTY_SRC"
  echo "source: $(source_description)"
  exit 0
fi

check_header_version() {
  local hdr
  hdr="$(grep -E '^#define GHOSTTY_VT_VERSION "' "$GHOSTTY_SRC/include/ghostty/vt/version.h" | cut -d'"' -f2)"
  if [[ "$hdr" != "$GHOSTTY_VERSION" ]]; then
    echo "Header version $hdr does not match pinned ghostty.vt.version=$GHOSTTY_VERSION" >&2
    exit 1
  fi
}

# ----------------------------------------------------------------------------- git mode
if [[ "$GHOSTTY_SOURCE_MODE" == "git" ]]; then
  if [[ ! -d "$GHOSTTY_SRC/.git" ]]; then
    git clone --filter=blob:none --no-checkout "$GHOSTTY_REPO" "$GHOSTTY_SRC"
  fi
  git -C "$GHOSTTY_SRC" fetch --quiet --tags origin || true
  if ! git -C "$GHOSTTY_SRC" cat-file -e "$GHOSTTY_COMMIT^{commit}" 2>/dev/null; then
    git -C "$GHOSTTY_SRC" fetch --quiet origin "$GHOSTTY_COMMIT"
  fi
  git -C "$GHOSTTY_SRC" -c advice.detachedHead=false checkout --quiet --force "$GHOSTTY_COMMIT"
  tag_commit="$(git -C "$GHOSTTY_SRC" rev-parse "$GHOSTTY_TAG^{commit}" 2>/dev/null || echo missing)"
  [[ "$tag_commit" == "$GHOSTTY_COMMIT" ]] || echo "WARNING: tag $GHOSTTY_TAG resolves to $tag_commit, pin is $GHOSTTY_COMMIT" >&2
  check_header_version
  echo "Ghostty (git) pinned at $GHOSTTY_COMMIT ($GHOSTTY_TAG) in $GHOSTTY_SRC"
  exit 0
fi

# ------------------------------------------------------------------------- tarball mode
BASE="$(prop ghostty.release.base)"
SRC_FILE="$(prop ghostty.source.file)"
DEPS_FILE="$(prop ghostty.deps.file)"
PUBKEY="$(prop ghostty.minisign.pubkey)"
DL="$DIST_DIR/downloads"
mkdir -p "$DL"

fetch() { # fetch <file>: download once; files are immutable per version
  if [[ ! -s "$DL/$1" ]]; then
    echo "Downloading $BASE/$1"
    curl -fsSL --retry 3 -o "$DL/$1.part" "$BASE/$1"
    mv "$DL/$1.part" "$DL/$1"
  fi
}

verify_sha() { # verify_sha <file> <expected>
  local actual
  actual="$(sha256_of "$DL/$1")"
  if [[ "$actual" != "$2" ]]; then
    echo "CHECKSUM MISMATCH for $1: expected $2, got $actual. Deleting it." >&2
    rm -f "$DL/$1"
    exit 1
  fi
  echo "OK sha256 $1"
}

for f in "$SRC_FILE" "$DEPS_FILE" SHA256SUMS; do fetch "$f"; done
verify_sha "$SRC_FILE" "$SOURCE_SHA256"
verify_sha "$DEPS_FILE" "$DEPS_SHA256"

# Cross-check: the release's own SHA256SUMS must list the same hashes we pinned.
for pair in "$SOURCE_SHA256  $SRC_FILE" "$DEPS_SHA256  $DEPS_FILE"; do
  grep -qxF "$pair" "$DL/SHA256SUMS" || { echo "Pinned hash not in release SHA256SUMS: $pair" >&2; exit 1; }
done
echo "OK pinned hashes match release SHA256SUMS"

if command -v minisign >/dev/null 2>&1; then
  for f in SHA256SUMS "$SRC_FILE" "$DEPS_FILE"; do
    fetch "$f.minisig"
    minisign -Vq -P "$PUBKEY" -m "$DL/$f" -x "$DL/$f.minisig" || { echo "SIGNATURE CHECK FAILED for $f" >&2; exit 1; }
    echo "OK minisign $f"
  done
elif [[ "${REQUIRE_SIGNATURE:-0}" == "1" ]]; then
  echo "REQUIRE_SIGNATURE=1 but minisign is not installed" >&2
  exit 1
else
  echo "NOTE: minisign not installed; relied on pinned SHA-256 only (install minisign to also verify signatures)"
fi

# Unpack fresh so stale build output can't leak into a build.
rm -rf "$GHOSTTY_SRC" "$GHOSTTY_DEPS"
tar -xzf "$DL/$SRC_FILE" -C "$DIST_DIR"
tar -xzf "$DL/$DEPS_FILE" -C "$DIST_DIR"
[[ -d "$GHOSTTY_SRC" && -d "$GHOSTTY_DEPS" ]] || { echo "unexpected tarball layout" >&2; exit 1; }
check_header_version
echo "$SOURCE_SHA256 $DEPS_SHA256" > "$GHOSTTY_SRC/$MARKER"
echo "libghostty-vt $GHOSTTY_VERSION verified and unpacked in $GHOSTTY_SRC (deps: $GHOSTTY_DEPS)"

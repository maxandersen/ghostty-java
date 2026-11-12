#!/usr/bin/env bash
# Fetch the pinned Ghostty source into $GHOSTTY_SRC (default: .ghostty-src) and
# verify it is exactly at the commit recorded in third_party/ghostty.properties.
#
#   scripts/pin-upstream.sh            # clone/checkout pinned commit
#   scripts/pin-upstream.sh --print    # print pin info
source "$(dirname "$0")/common.sh"

if [[ "${1:-}" == "--print" ]]; then
  echo "repo=$GHOSTTY_REPO tag=$GHOSTTY_TAG commit=$GHOSTTY_COMMIT src=$GHOSTTY_SRC"
  exit 0
fi

if [[ ! -d "$GHOSTTY_SRC/.git" ]]; then
  git clone --filter=blob:none --no-checkout "$GHOSTTY_REPO" "$GHOSTTY_SRC"
fi
git -C "$GHOSTTY_SRC" fetch --quiet --tags origin || true
if ! git -C "$GHOSTTY_SRC" cat-file -e "$GHOSTTY_COMMIT^{commit}" 2>/dev/null; then
  git -C "$GHOSTTY_SRC" fetch --quiet origin "$GHOSTTY_COMMIT"
fi
git -C "$GHOSTTY_SRC" -c advice.detachedHead=false checkout --quiet --force "$GHOSTTY_COMMIT"

# The tag must still point at the pinned commit (detects re-tagging upstream).
tag_commit="$(git -C "$GHOSTTY_SRC" rev-parse "$GHOSTTY_TAG^{commit}" 2>/dev/null || echo missing)"
if [[ "$tag_commit" != "$GHOSTTY_COMMIT" ]]; then
  echo "WARNING: tag $GHOSTTY_TAG resolves to $tag_commit, pin is $GHOSTTY_COMMIT" >&2
fi

hdr_version="$(grep -E '^#define GHOSTTY_VT_VERSION "' "$GHOSTTY_SRC/include/ghostty/vt/version.h" | cut -d'"' -f2)"
expected="$(prop ghostty.vt.version)"
if [[ "$hdr_version" != "$expected" ]]; then
  echo "Header version $hdr_version does not match pinned ghostty.vt.version=$expected" >&2
  exit 1
fi
echo "Ghostty pinned at $GHOSTTY_COMMIT ($GHOSTTY_TAG), header version $hdr_version, in $GHOSTTY_SRC"

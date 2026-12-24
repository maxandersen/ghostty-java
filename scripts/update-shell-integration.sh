#!/usr/bin/env bash
# Refresh only the shell resources. No Zig, dependency archive or native build needed.
source "$(dirname "$0")/common.sh"

file="$(prop ghostty.source.file)"
archive="$DIST_DIR/downloads/$file"
mkdir -p "$DIST_DIR/downloads"
stage="$(mktemp -d "$DIST_DIR/shell.XXXXXXXX")"
trap 'rm -rf "$stage"' EXIT
if [[ ! -s "$archive" ]]; then
  curl -fsSL --retry 3 "$(prop ghostty.release.base)/$file" -o "$stage/$file"
  archive="$stage/$file"
fi
if [[ "$(sha256_of "$archive")" != "$SOURCE_SHA256" ]]; then
  echo "Checksum mismatch for $archive; expected $SOURCE_SHA256" >&2
  exit 1
fi
if [[ "$archive" == "$stage/$file" ]]; then mv "$archive" "$DIST_DIR/downloads/$file"; fi

base="libghostty-vt-$GHOSTTY_VERSION"
tar -xzf "$DIST_DIR/downloads/$file" -C "$stage" "$base/LICENSE" \
  "$base/src/shell-integration/"{bash/{ghostty.bash,bash-preexec.sh},zsh/{.zshenv,ghostty-integration},fish/vendor_conf.d/ghostty-shell-integration.fish}
resources="$ROOT/terminal/pty/src/main/resources"
mkdir -p "$resources/META-INF"
cp "$stage/$base/LICENSE" "$resources/META-INF/ghostty-LICENSE"
cp -R "$stage/$base/src/shell-integration" "$resources/"
echo "Updated shell integration from $file ($SOURCE_SHA256). Review scripts and license notices before committing."

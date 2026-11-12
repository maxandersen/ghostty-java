#!/usr/bin/env bash
# Shared helpers for ghostty-vt-java build scripts. Source, don't execute.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PIN_FILE="$ROOT/third_party/ghostty.properties"

prop() { # prop <key>
  grep -E "^$1=" "$PIN_FILE" | head -1 | cut -d= -f2-
}

GHOSTTY_VERSION="$(prop ghostty.vt.version)"
GHOSTTY_REPO="$(prop ghostty.repo)"
GHOSTTY_TAG="$(prop ghostty.tag)"
GHOSTTY_COMMIT="$(prop ghostty.commit)"
SOURCE_SHA256="$(prop ghostty.source.sha256)"
DEPS_SHA256="$(prop ghostty.deps.sha256)"

# tarball (default): verified release tarballs, offline build.
# git: a checkout at ghostty.commit (for pinning unreleased commits; fetches deps at build time).
GHOSTTY_SOURCE_MODE="${GHOSTTY_SOURCE_MODE:-tarball}"
DIST_DIR="$ROOT/.ghostty-dist"
if [[ "$GHOSTTY_SOURCE_MODE" == "git" ]]; then
  GHOSTTY_SRC="${GHOSTTY_SRC:-$ROOT/.ghostty-src}"
  GHOSTTY_DEPS=""
else
  GHOSTTY_SRC="${GHOSTTY_SRC:-$DIST_DIR/libghostty-vt-$GHOSTTY_VERSION}"
  GHOSTTY_DEPS="${GHOSTTY_DEPS:-$DIST_DIR/libghostty-vt-$GHOSTTY_VERSION-deps}"
fi
MARKER=".ghostty-vt-java-verified"

# Platform classifier, matching the Java-side mapping in GhosttyPlatform.
platform_classifier() {
  local os arch
  case "$(uname -s)" in
    Darwin) os=osx ;;
    Linux) os=linux ;;
    MINGW*|MSYS*|CYGWIN*) os=windows ;;
    *) echo "unsupported OS: $(uname -s)" >&2; return 1 ;;
  esac
  case "$(uname -m)" in
    arm64|aarch64) arch=aarch64 ;;
    x86_64|amd64) arch=x86_64 ;;
    *) echo "unsupported arch: $(uname -m)" >&2; return 1 ;;
  esac
  echo "$os-$arch"
}

native_lib_name() {
  case "$(platform_classifier)" in
    osx-*) echo "libghostty-vt.dylib" ;;
    windows-*) echo "ghostty-vt.dll" ;;
    *) echo "libghostty-vt.so" ;;
  esac
}

sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1" | cut -d' ' -f1
  else shasum -a 256 "$1" | cut -d' ' -f1; fi
}

# Description of the source in use, recorded next to built binaries.
source_description() {
  if [[ "$GHOSTTY_SOURCE_MODE" == "git" ]]; then
    echo "git $GHOSTTY_REPO@$GHOSTTY_COMMIT"
  else
    echo "tarball $(prop ghostty.source.file) sha256=$SOURCE_SHA256 + $(prop ghostty.deps.file) sha256=$DEPS_SHA256"
  fi
}

require_src() {
  if [[ "$GHOSTTY_SOURCE_MODE" == "git" ]]; then
    if [[ ! -d "$GHOSTTY_SRC/.git" ]]; then
      echo "Ghostty checkout not found at $GHOSTTY_SRC. Run GHOSTTY_SOURCE_MODE=git scripts/pin-upstream.sh." >&2
      exit 1
    fi
    local head
    head="$(git -C "$GHOSTTY_SRC" rev-parse HEAD)"
    if [[ "$head" != "$GHOSTTY_COMMIT" ]]; then
      echo "Ghostty checkout at $GHOSTTY_SRC is at $head, expected pinned $GHOSTTY_COMMIT." >&2
      exit 1
    fi
  else
    # The marker is written by pin-upstream.sh only after checksum (and signature) verification.
    if [[ ! -f "$GHOSTTY_SRC/$MARKER" || "$(cat "$GHOSTTY_SRC/$MARKER")" != "$SOURCE_SHA256 $DEPS_SHA256" ]]; then
      echo "Verified libghostty-vt $GHOSTTY_VERSION sources not found at $GHOSTTY_SRC." >&2
      echo "Run scripts/pin-upstream.sh first." >&2
      exit 1
    fi
    if [[ "$(tr -d '[:space:]' < "$GHOSTTY_SRC/LIB_VERSION")" != "$GHOSTTY_VERSION" ]]; then
      echo "LIB_VERSION in $GHOSTTY_SRC does not match pinned $GHOSTTY_VERSION" >&2
      exit 1
    fi
  fi
}

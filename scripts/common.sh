#!/usr/bin/env bash
# Shared helpers for ghostty-vt-java build scripts. Source, don't execute.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PIN_FILE="$ROOT/third_party/ghostty.properties"

prop() { # prop <key>
  grep -E "^$1=" "$PIN_FILE" | head -1 | cut -d= -f2-
}

GHOSTTY_REPO="$(prop ghostty.repo)"
GHOSTTY_TAG="$(prop ghostty.tag)"
GHOSTTY_COMMIT="$(prop ghostty.commit)"
GHOSTTY_SRC="${GHOSTTY_SRC:-$ROOT/.ghostty-src}"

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

require_src() {
  if [[ ! -d "$GHOSTTY_SRC/.git" ]]; then
    echo "Ghostty source not found at $GHOSTTY_SRC. Run scripts/pin-upstream.sh first." >&2
    exit 1
  fi
  local head
  head="$(git -C "$GHOSTTY_SRC" rev-parse HEAD)"
  if [[ "$head" != "$GHOSTTY_COMMIT" ]]; then
    echo "Ghostty source at $GHOSTTY_SRC is at $head, expected pinned $GHOSTTY_COMMIT." >&2
    echo "Run scripts/pin-upstream.sh to reset it." >&2
    exit 1
  fi
}

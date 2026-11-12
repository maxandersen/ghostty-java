#!/usr/bin/env bash
# Verification job:
#  1. Regenerate bindings into a temp dir and diff against the committed sources
#     (detects hand edits and header drift).
#  2. If a native library is staged in native-build/<classifier>, check that every
#     GHOSTTY_API function declared in the pinned (non-wasm) headers is exported.
source "$(dirname "$0")/common.sh"
require_src
status=0

TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
"$(dirname "$0")/generate-bindings.sh" "$TMP" >/dev/null
PKG_DIR=io/github/maxandersen/ghosttyvt/ffm/generated
if diff -ru "$ROOT/ghostty-vt-ffm/src/main/java/$PKG_DIR" "$TMP/$PKG_DIR" > "$TMP/diff.txt"; then
  echo "OK: generated bindings are up to date"
else
  echo "FAIL: generated bindings differ from a fresh generation:"; head -50 "$TMP/diff.txt"; status=1
fi

LIB="$ROOT/native-build/$(platform_classifier)/$(native_lib_name)"
if [[ -f "$LIB" ]]; then
  # Declarations: every GHOSTTY_API function outside wasm.h (wasm-only symbols).
  find "$GHOSTTY_SRC/include/ghostty" -name '*.h' ! -name wasm.h -print0 | xargs -0 cat \
    | perl -0pe 's{/\*.*?\*/}{}gs; s{//[^\n]*}{}g' \
    | perl -0ne 'while (/GHOSTTY_API[^;(]*?\b(ghostty_[a-z0-9_]+)\s*\(/g) { print "$1\n" }' \
    | sort -u > "$TMP/declared.txt"
  if command -v nm >/dev/null; then
    # Exported dynamic symbols. Stripped ELF has no regular symtab, so use -D there.
    if [[ "$LIB" == *.so ]]; then
      nm -D --defined-only "$LIB" | awk '$2 ~ /T/ {print $3}' | grep '^ghostty_' | sort -u > "$TMP/exported.txt"
    else
      nm -gU "$LIB" | awk '$2 ~ /T/ {print $3}' | sed 's/^_//' | grep '^ghostty_' | sort -u > "$TMP/exported.txt"
    fi
    missing="$(comm -23 "$TMP/declared.txt" "$TMP/exported.txt")"
    if [[ -n "$missing" ]]; then
      echo "FAIL: declared but not exported by $LIB:"; echo "$missing"; status=1
    else
      echo "OK: all $(wc -l < "$TMP/declared.txt" | tr -d ' ') declared functions are exported by $(basename "$LIB")"
    fi
  fi
else
  echo "SKIP: no staged native library at $LIB"
fi
exit $status

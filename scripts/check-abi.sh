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
COMMITTED="$ROOT/ghostty-vt-ffm/src/main/java/$PKG_DIR"
if diff -ru "$COMMITTED" "$TMP/$PKG_DIR" > "$TMP/diff.txt"; then
  echo "OK: generated bindings are up to date"
elif [[ "$(uname -s)" != Darwin ]] && diff -ru \
       <(cd "$COMMITTED" && cat *.java | sed 's/C_LONG_LONG/C_LONG/g') \
       <(cd "$TMP/$PKG_DIR" && cat *.java | sed 's/C_LONG_LONG/C_LONG/g') > /dev/null; then
  # The committed bindings are generated on macOS (the canonical platform). On Linux, jextract
  # spells uint64_t as C_LONG instead of C_LONG_LONG; both are 64-bit on LP64, so this is the
  # same ABI. Anything else differing still fails.
  echo "OK: generated bindings are LP64-equivalent (only C_LONG vs C_LONG_LONG spelling differs on $(uname -s))"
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
    # POSIX format (name first) is the same for GNU and LLVM nm. ELF symbols are versioned
    # (ghostty_alloc@@GHOSTTY_VT_1.0): strip the version; Mach-O names have a leading '_'.
    if [[ "$LIB" == *.so ]]; then NMARGS=(-D --defined-only); else NMARGS=(-gU); fi
    nm "${NMARGS[@]}" --format=posix "$LIB" | awk '$2 ~ /^[TW]$/ {print $1}' \
      | sed -e 's/@.*//' -e 's/^_//' | grep '^ghostty_' | sort -u > "$TMP/exported.txt"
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

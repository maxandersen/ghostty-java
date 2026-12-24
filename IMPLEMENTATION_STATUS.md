# Implementation status

Date: 2026-11-12 · Version 0.1.0-SNAPSHOT · Primary platform: macOS 26.0.1 / Apple M4 (osx-aarch64)

## Native pin

| | |
|---|---|
| Upstream | https://github.com/ghostty-org/ghostty |
| Source | Signed release tarballs `libghostty-vt-1.0.1.tar.gz` (sha256 `333dfce9…37aa`) + `libghostty-vt-1.0.1-deps.tar.gz` (sha256 `91a4e109…356d`) from release.files.ghostty.org; minisign signatures verified with upstream's release key |
| Tag / commit | `vt-1.0.1` / `108cacb17ed8990840cd14abfce43d8ed8503ca1` (informational + git fallback mode; latest `vt-*` release; `main` was at `72ac7dce`, header 1.0.2, deliberately not used) |
| Header version | 1.0.1 (`GHOSTTY_VT_VERSION`), runtime `ghostty_version()` = `1.0.1` |
| ABI | C ABI stable since 1.0 (per `vt.h`). 209 exported functions = all non-wasm `GHOSTTY_API` declarations |
| License | MIT (Ghostty). Reproduced in `NOTICE` |
| Toolchain | Zig 0.17.1, jextract 25+2-4 (LibClang 13), JDK 25.0.2 (Oracle OpenJDK), Maven 3.9.14 |
| osx-aarch64 lib SHA-256 | `f93e2f7e693ec463838fda21da4bb45b15f4eb546a40ca2a8b9f44b6954477a8` (identical across: 2 clean git builds, the offline tarball build, and a build without `-Dcpu=baseline`) |
| osx-x86_64 lib SHA-256 | `af95d4fdc84eca2efffea544b563e42e7c000365611c8adcd8f8c3db014d788d` (local SDK 26.2; CI builds differ only in the embedded SDK version) |
| linux-x86_64 / linux-aarch64 SHA-256 | `4459d3cc92645d5af7a9e4b41fc0d1bf58a957d39e3f6acb7ff8ddf69673fc3c` / `073bc49a507065071d5e9899f04bf11090ba83087030ecca0fa87660b81b801a` (identical CI-native vs local cross) |

## Milestones

| Milestone | Status |
|---|---|
| M0 verify & bootstrap | **Done** |
| M1 minimal end-to-end library | **Done** (exit criteria met on osx-aarch64) |
| M2 host integration & rendering | **Done for the wrapped subset**; remaining callbacks are raw-only |
| M3 Kitty graphics & animation | **Done** (no-UI fixture tests; PNG needs a host decoder) |
| M4 portable release | **Partial**: 4 of 6 platforms verified in CI (https://github.com/maxandersen/ghostty-java/actions/runs/43278548345); Windows verified locally, Windows CI and Central release pending |

### Implemented (with tests)

* **Build/repo**: Maven multi-module (`ghostty-vt-ffm`, `ghostty-vt`, `ghostty-vt-natives`,
  `ghostty-terminal`, `ghostty-pty`, `ghostty-javafx`, `ghostty-tamboui`, `ghostty-swing`, `examples`), JPMS modules, Java 25 `release`, MIT `LICENSE`, `NOTICE`, `.github/workflows/ci.yml`.
* **Scripts**: `pin-upstream.sh` (downloads the release tarballs; checks pinned SHA-256, the
  release `SHA256SUMS` and minisign signatures; refuses tampered files; git fallback mode),
  `build-native.sh` (offline `--system` build with an empty Zig cache, host + cross, reproducible
  via `-Dstrip=true`, `-Dcpu=baseline`, writes `.sha256` + provenance properties),
  `generate-bindings.sh` (deterministic; filters to `include/ghostty/**`; sets symbol lookup and
  the pointer-width layout), `check-abi.sh` (regen+diff and declared⊆exported).
* **Raw FFM module**: complete generated bindings for `vt.h` + all nested headers (209/209
  functions, all structs, unions, callbacks, constants). `GhosttyLibrary` loader: explicit path →
  opt-in system library → bundled jar (SHA-256 verified), version/ABI check before use,
  diagnostics with path/expected/actual/OS/arch/native-access flag. `GhosttyInline` for
  `static inline` helpers jextract can't bind.
* **Facade**: `GhosttyTerminal` (create/write ×4/resize/reset/close, cursor, title, pwd, modes,
  active screen, default colors, hyperlink lookup, scoped + unsafe native handle),
  `RenderState` (reused native state/iterators, update/damage/clean, cursor, colors, rows,
  dirty-row iteration, image placements), `TerminalRow`/`CellView` (borrowed, generation-checked),
  owned `TerminalCell`/`CellStyle`/`TerminalColor`/…, `TerminalEffects` (write_pty, bell, title,
  pwd, program status, semantic prompt, progress), `Search`, `Scrollback` (top/bottom/delta/row/prompt, scrollbar, row counts, max lines),
  `TerminalInput` (key, mouse, focus, paste encoders + paste safety), `KittyGraphics` (storage
  limit, storage generation, image metadata, scoped zero-copy pixels, owned copies, animation tick).
* **Interactive examples**: `FxTerminal`, `SwingTerminal` and `TamboTerminal` share `PtySession`. See [terminal features](terminal/README.md).
* **Headless examples**: `smoke`, `ansi-stream`, `raw-ffm` (same
  plain-text output as `ansi-stream`, raw bindings only, reads real native state), `render-damage`
  (+ micro-benchmark), `kitty-images`.
* **Docs**: README, `docs/{architecture,ownership,native-build,compatibility,api-notes}.md`.

### Tests — 72, all passing (`mvn verify`)

| Class | # | Covers |
|---|---|---|
| `RawBindingsTest` (ffm) | 6 | direct generated calls, by-value struct arg, raw error codes, version constants, 68 layouts vs native manifest |
| `LoaderTest` (ffm) | 8 | fresh-JVM: bundled, explicit path, missing file, non-library, extract dir reuse, **ABI mismatch with a compiled fake 2.0.0 library**, platform mapping, inline helpers |
| `TerminalTextTest` | 17 | ASCII, Example A, every-boundary split of CSI/OSC, byte-by-byte, split UTF-8, combining marks, wide + spacer tail/head, wrapping, row ids across scroll, hyperlinks, title/pwd, alt screen, segment writes, >64 KiB writes |
| `StylingTest` | 9 | ANSI 16, 256 (resolved via palette), truecolor fg/bg, SGR attrs, 5 underline styles + color, reset, primitive accessors, colors/palette, reverse video |
| `LifecycleTest` | 12 | invalid dims/ranges, close idempotence + post-close ISE, stale views, read-before-update, owned values outlive close, resize/reflow, native error → `GhosttyException`, raw call via `withNativeHandle`, cross-thread hand-off |
| `DamageTest` | 3 | FULL→NONE→Rows, clean semantics, accumulation without clean, screen switch |
| `EffectsTest` | 6 | DECRQM/DSR/DA replies, split query, unregister, bell/title/pwd, callback exceptions never reach C, reentrancy rejected |
| `InputTest` | 4 | legacy/DECCKM/Kitty keys, SGR mouse, focus, bracketed paste, paste safety, close |
| `ScrollbackTest` | 2 | viewport scrolling, max-lines |
| `KittyGraphicsTest` | 4 | RGBA storage + placement, three generations, scoped pixels can't escape, animation frames, disabled by default |
| `HotPathAllocationTest` | 1 | full-grid traversal allocates < 1 byte/cell/frame |

## Exact commands and results

```
scripts/pin-upstream.sh        → OK sha256 (both tarballs) · OK pinned hashes match release SHA256SUMS
                                 OK minisign SHA256SUMS / source / deps · verified and unpacked
  (tamper test: one appended byte → "CHECKSUM MISMATCH … Deleting it.", exit 1; build refuses)
scripts/build-native.sh        → (with HTTP(S)_PROXY pointed at a dead port, i.e. offline)
                                 Staged native-build/osx-aarch64/libghostty-vt.dylib (sha256 f93e2f7e…)   ~2m20s with empty cache
GHOSTTY_SOURCE_MODE=git …      → same sha256 f93e2f7e… (git fallback still works)
scripts/generate-bindings.sh   → Including 1449 ghostty symbols; Generated 104 files
scripts/check-abi.sh           → OK: generated bindings are up to date
                                 OK: all 209 declared functions are exported by libghostty-vt.dylib
mvn -B clean install           → ffm: Tests run: 14, Failures: 0 · facade: Tests run: 58, Failures: 0 · BUILD SUCCESS
JAVA_HOME=<Temurin 25.0.5 x64> mvn -pl core/ffm,core/vt test
                               → platform osx-x86_64 (Rosetta 2): 14 + 58 tests, BUILD SUCCESS
mvn -q -pl examples/<x> exec:exec   → smoke: "SMOKE OK"; ansi-stream and raw-ffm print identical screens
mvn dependency:tree (ghostty-vt, ghostty-vt-ffm) → compile deps: only ghostty-vt-ffm; test: junit, natives, Gson (manifest check)
```

### Performance observation (not an SLA)

`examples/src/main/examples/RenderDamageDemo.java`, Apple M4, macOS, OpenJDK 25.0.2, 120×40 terminal:

| Measurement | Result |
|---|---|
| `write()` of a colored build-log-like stream (14.4 MiB) | ≈ 400–500 MiB/s |
| update + full traversal, 4 primitive reads/cell (4800 cells) | ≈ 220–370 µs/frame, **≈ 1.4 KB allocated/frame (0.3 B/cell)** |
| update + dirty rows only (1 row changed) | ≈ 12–20 µs/frame, ≈ 0.7 KB/frame |

The benchmark caught two hot-path bugs during development (eager error-message string
concatenation: 222 B/cell; `Enum.values()` cloning: 32 B/cell); both fixed and guarded by
`HotPathAllocationTest`.

## Discrepancies and findings (vs. plan / headers)

1. Upstream `main` had moved to header 1.0.2; pinned to the immutable `vt-1.0.1` release instead.
2. No native dirty-row array exists: row damage comes from `ghostty_render_state_row_iterator_next_dirty`
   and per-row flags; dirty flags persist until `ghostty_render_state_clean`.
3. Iterators/cells are *filled* via `get(..., &handle)`, not returned.
4. `ghostty_mode_new` is `static inline` → no `GHOSTTY_MODE_*` constants in generated code;
   `GHOSTTY_STYLE_UNDERLINE`/`GHOSTTY_INIT_SIZED` are function-like macros → `GhosttyInline`.
5. jextract turns handle typedefs into `GhosttyVt` fields; `import static GhosttyVt.*` shadows the
   facade `GhosttyTerminal` class.
6. Render-state fg/bg only track the terminal once *both* have values (upstream render.zig) →
   added `setDefaultColors`.
7. **OSC 10/11 color changes don't set render-state dirty** (damage stays NONE) while OSC 4 palette
   changes report FULL. Possibly an upstream bug; not yet reported upstream. Documented; the facade
   does not paper over it.
8. Kitty graphics need `KITTY_IMAGE_STORAGE_LIMIT` set before images are accepted.
9. `ghostty_key_event_set_utf8` borrows its text; `ghostty_paste_encode` mutates its input.
10. Plan mentioned `key.h`/`mouse.h` encoders: the real APIs live in `key/{event,encoder}.h` and
    `mouse/{event,encoder}.h`.
11. Native builds aren't bit-reproducible on macOS without `-Dstrip=true` (debug map with absolute
    paths and mtimes); fixed by default flags.
12. Upstream recommends `-Dcpu=baseline` for distributable builds; added. On macOS Ghostty's build
    already forces a generic CPU (`genericMacOSTarget`), so it only changes Linux builds.
13. A git checkout needs `-Demit-lib-vt`; the release tarball doesn't (its `LIB_VERSION` file
    selects the library build). Upstream warns checkouts and tarballs are not the same; for
    1.0.1 they produced identical binaries here.

## CI (GitHub Actions, maxandersen/ghostty-java)

Run https://github.com/maxandersen/ghostty-java/actions/runs/43278548345: all 6 jobs green.

| Job | Result |
|---|---|
| native-and-test macos-15 (osx-aarch64) | signed tarballs verified, offline build, 14 + 58 tests, smoke |
| native-and-test macos-15-intel (osx-x86_64) | same |
| native-and-test ubuntu-24.04 (linux-x86_64) | same + glibc ≤ 2.28 assertion (needs 2.27) + smoke in `rockylinux:8` (`ldd (GNU libc) 2.28`) |
| native-and-test ubuntu-24.04-arm (linux-aarch64) | same |
| bindings-up-to-date macos-15 | regenerated bindings byte-identical to the committed ones; 209/209 exported |
| bindings-up-to-date ubuntu-24.04 | LP64-equivalent (only `C_LONG` vs `C_LONG_LONG`); 209/209 exported from the `.so` |

The first CI runs found three real problems, all fixed:
1. `check-abi.sh` used `nm` output that differs between GNU and LLVM, and ELF exports are
   versioned (`ghostty_alloc@@GHOSTTY_VT_1.0`), so nothing matched → POSIX format + strip version.
2. jextract on Linux emits `C_LONG` where macOS emits `C_LONG_LONG` for `uint64_t` → macOS is the
   canonical generator; Linux verifies LP64 equivalence.
3. **The native Linux build required GLIBC_2.36** (the runner's glibc) → Linux targets now always
   pin `linux-gnu.2.28`. Side effect: CI-native and macOS-cross Linux builds are byte-identical.

## Unverified

* `-Dghostty.vt.useSystemLibrary=true` resolution path has no automated test.
* The `Cleaner` leak fallback is not tested (GC-timing dependent).
* Thread-safety beyond "one writer + one render thread" hand-off.

## Blockers / deferred

| Item | Blocker / reason |
|---|---|
| Windows CI | Windows 11 on Arm: both native Arm64 and emulated x64 passed 71 tests + classifier smoke (Unix fake-library test skipped). Hosted jobs added, not yet run. |
| Maven Central release | groupId `dk.xam.ghostty` chosen; the `dk.xam` namespace must be verified on Central (DNS TXT on xam.dk); signing/staging setup not done (`-Prelease` only attaches sources + javadoc). |
| License review for redistributed binaries | Statically linked third-party code (simdutf, wuffs, highway, …) fetched by the Zig build needs a NOTICE review before publishing `ghostty-vt-natives`. |
| macOS notarization | Binaries are ad-hoc linker-signed only. |
| Facade coverage of remaining callbacks | clipboard read/write (OSC 52), enquiry, XTVERSION, size/color-scheme/device-attribute queries, notifications, render hold — available via raw bindings only. |
| Facade coverage of other subsystems | general formatting, selection gesture handles, snapshot/restore, OSC/SGR parsers, tracked grid refs, overscan, `vt_write_until`, compression, custom allocator, `sys` logging — raw only. |
| Overscan | `RenderState` assumes no overscan (rows == viewport); setting overscan via the raw API breaks the row index mapping. |
| Kitty PNG | Install `KittyPng.install()` from `ghostty-terminal` or supply a host decoder via `KittyGraphics.installPngDecoder`. |
| JBang scripts, native-image, Tamboui adapter | Optional extensions (plan §13), not started. |

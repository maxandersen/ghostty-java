# ghostty-vt-java — Implementation Plan and Agent Specification

**Status:** Implementation-ready plan (proposed APIs, not claims of existing Java bindings)  
**Date:** 2026-11-12  
**Target:** Java 25+, Maven, Foreign Function & Memory (FFM) API  
**Mission:** A small, standalone, UI-independent Java binding for the public `libghostty-vt` C API, with an ergonomic thin facade **and full low-level FFM access**.

## 0. Instructions to the coding agent

You are implementing an **independent library**, not a Java terminal emulator and not an integration into GhosttyFX, IntelliJ, Tamboui, or Valp. Work incrementally to a running end-to-end demonstration. **Inspect the upstream C headers and examples in the pinned revision before writing or generating binding code.** Signatures and ownership rules in the headers are authoritative; this document's Java declarations are API proposals and may be refined for correctness.

Follow these execution rules:

1. Establish a working repository, build, and smoke test before expanding scope.
2. Pin the native Ghostty source by immutable commit SHA and record the C ABI version. Do not build against a moving `main` for reproducible releases.
3. Prefer direct FFM (`java.lang.foreign`) and generated bindings (jextract where practical). **Do not hand-maintain a parallel C ABI.** A minimal C shim is allowed only when essential, with an explicit explanation and tests.
4. Do not introduce Kotlin, JavaFX, Swing, IntelliJ Platform, JLine, Pty4J, or other UI/process libraries into published core modules.
5. Implement and prove ownership, lifetimes, serialization, and native callbacks before attempting concurrency optimization.
6. Don't claim zero-copy where the native API does not guarantee stable borrowed memory.
7. Build and run tests locally; mark anything unverified as unverified in the final implementation report.
8. Treat native code, downloaded artifacts, and injected terminal streams as untrusted inputs. Never silently download executables at runtime.
9. Deliver actual code, runnable examples, tests, documentation, and a report of completed/deferred items. **Do not stop after producing another plan.**

### Immediate first action

Inspect these upstream locations (all specific API signatures must be verified against the selected revision):

- `https://github.com/ghostty-org/ghostty/tree/main/include/ghostty/vt`
- `include/ghostty/vt/terminal.h` — create/free/write/resize, state, callbacks
- `include/ghostty/vt/render.h` — render state, updates, row and image iterators, dirty tracking
- `include/ghostty/vt/kitty_graphics.h` — image storage, pixels, generations, animation ticks
- `include/ghostty/vt/io.h` — reader/writer callback conventions
- `include/ghostty/vt/key.h`, `mouse.h`, `paste.h` — input-related building blocks
- `include/ghostty/vt/version.h`, `types.h`, `allocator.h` — ABI, result codes, ownership
- `https://github.com/vlaaad/ghosttyfx` — Java/FFM generation and native distribution inspiration
- `https://github.com/JetBrains/intellij-community/tree/master/plugins/terminal/emulator` — model, dirty tracking, native packaging inspiration; **do not depend on IntelliJ/Kotlin**

Do not assume the latest header set matches older blog posts or examples. Record discrepancies.

## 1. Goals and non-goals

### Goals

- Simple Java usage: create a terminal, feed arbitrary byte chunks, resize, inspect screen and cursor, close.
- **Complete access to the native public C API** through the published generated FFM module, including functions not yet wrapped by Java facade.
- Low-allocation rendering path: reuse native render state and provide scoped row/cell iteration without building a Java mirror of the entire grid.
- Explicit, testable native ownership rules.
- Platform-native binary loading and clear diagnostics.
- Terminal protocol effects/responses and Kitty graphics support through progressively enriched API, without requiring a PTY.
- Portable Maven-published artifacts; run examples on macOS ARM64 initially, then support other platforms.
- Design for consumption by Tamboui, Valp, JavaFX, Swing, CLI, and third-party terminal integrations.

### Non-goals

- Implementing VT parsing or maintaining an independent Java screen model.
- Creating an actual terminal UI/renderer, a shell launcher, PTY manager, SSH client, or input reader.
- Universal backend-agnostic terminal-emulator interface or multiple emulator backends in v0.1.
- Automatic runtime binary downloading.
- Exposing mutable native pointers as safe across arbitrary threads or updates.
- Releasing under an official Ghostty namespace without upstream agreement.

## 2. Repository and deliverables

Use a namespace owned by the project; **`dev.ghostty` below is illustrative only**. Set actual groupId before publishing (e.g. an account-owned Maven Central namespace).

```text
ghostty-vt-java/
  README.md
  LICENSE
  NOTICE                  # if applicable after license review
  pom.xml                 # aggregator, dependencyManagement, profiles
  .github/workflows/ci.yml
  docs/
    architecture.md
    native-build.md
    ownership.md
    compatibility.md
    api-notes.md
  ghostty-vt-ffm/          # generated FFM Java source + loader interface
  ghostty-vt/              # hand-authored thin facade; depends on -ffm
  ghostty-vt-natives/      # platform packages / build scripts
  examples/
    smoke/
    ansi-stream/
    raw-ffm/
    render-damage/
    kitty-images/          # phase 2
  scripts/
    pin-upstream.sh
    generate-bindings.sh
    build-native.sh
    check-abi.sh
  third_party/             # pinned metadata; avoid vendoring unless needed
```

**At minimum, the agent must deliver:**

- Maven multi-module build and documented Java version requirement.
- Reproducible upstream source pin and binding-generation command.
- Generated FFM binding module (not just conceptual classes).
- `GhosttyTerminal` facade with create/write/resize/close.
- Reusable `RenderState` facade and basic cell/row/cursor read access.
- Public low-level access to native handles and generated functions.
- One runnable demo that feeds ANSI bytes into a terminal without PTY/UI dependencies.
- Tests for incomplete escape sequences, split UTF-8, styles, geometry, damage, close semantics.
- Documentation about thread safety, native ownership, image-data invalidation, native loading and compatibility.
- A `IMPLEMENTATION_STATUS.md` listing implemented, deferred, and unverified items.

## 3. Artifact boundaries

### `ghostty-vt-ffm`

- Java 25+ module exposing generated native FFM types, layouts, symbol lookup and function invokers for **all public `include/ghostty/vt/*.h` headers**, including nested headers.
- Generated package separated from handwritten code; retain native naming for traceability.
- Stable public escape hatch to all C API functions available at the pinned native version.
- ABI/test helpers; raw interfaces may be explicitly unsafe and are not wrapped in a universal exception model.
- No UI/runtime engine abstraction.
- jextract source/version documented, deterministic regeneration checked by CI or a generation verification job.

### `ghostty-vt`

- Human-friendly Java facade using `ghostty-vt-ffm`.
- Does **not** hide raw access or duplicate native state.
- Group richer features into accessors (`input()`, `scrollback()`, `graphics()`), rather than crowd the terminal class.
- No frameworks or process transport dependencies.

### Native packages

Recommended coordinates (adjust after researching Maven Central conventions and classifier support):

- `ghostty-vt-native` classifier `osx-aarch64`
- `ghostty-vt-native` classifier `osx-x86_64`
- `ghostty-vt-native` classifier `linux-x86_64`
- `ghostty-vt-native` classifier `linux-aarch64`
- `ghostty-vt-native` classifier `windows-x86_64`
- `windows-aarch64` only once built and verified.

Favor a transparent loader that supports explicit paths, system libraries, then packaged native resources. No opaque runtime network fetches. Document macOS quarantine/signing caveats and the native build toolchain (Ghostty uses Zig).

## 4. Proposed Java facade API

These are **target contracts**, not guaranteed final signatures. If the upstream API requires adjustments, preserve the intent and document differences. Avoid methods that imply impossible lifetime guarantees.

```java
package example.vt; // replace with project-owned namespace

public interface GhosttyTerminal extends AutoCloseable {
    static GhosttyTerminal create(int columns, int rows) {
        return GhosttyProvider.open(columns, rows);
    }

    void write(byte[] bytes);
    void write(byte[] bytes, int offset, int length);
    void write(java.lang.foreign.MemorySegment bytes);

    default void write(String text) {
        write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    void resize(int columns, int rows);
    RenderState createRenderState();
    void withNativeHandle(java.util.function.Consumer<java.lang.foreign.MemorySegment> action);

    @Override void close();
}
```

**Behavior:**

- Byte-stream writes are synchronous; arbitrary chunks including incomplete CSI/OSC and UTF-8 are supported, preserving native parser state between writes.
- `write(String)` encodes UTF-8 but is only a convenience. The canonical path is bytes, not characters.
- Reject invalid dimensions and invalid buffer ranges with Java exceptions before native invocation.
- Create, native result-code translation, and close must be correct for partial native initialization/failure.
- `close()` idempotent; all later facade operations fail clearly (`IllegalStateException`).
- Public `withNativeHandle` is **scoped** and serializes with terminal mutation/close; it cannot make arbitrary native calls safe. Also expose explicitly unsafe raw access through a documented low-level mechanism if necessary.
- Native callbacks/upcalls and handle lifetime are strongly referenced and managed until native deregistration/close.

### Render-state API

Use **`RenderState`** rather than `Snapshot`: Ghostty also has a separate binary snapshot/restore subsystem (`snapshot.h`).

```java
public interface RenderState extends AutoCloseable {
    void update(); // captures the associated terminal's visible state
    int columns();
    int rows();
    RenderDamage damage();
    TerminalRow row(int index);
    Cursor cursor();
    void forEachRow(java.util.function.Consumer<TerminalRow> visitor);
    @Override void close();
}

public sealed interface RenderDamage {
    record None() implements RenderDamage {}
    record Full() implements RenderDamage {}
    record Rows(int[] indices) implements RenderDamage {}
}
```

**Implementation detail:** Verify whether dirty state can be mapped to actual dirty row indices, or only NONE/PARTIAL/FULL plus independent row IDs. If the native API does not return a ready-made dirty row list, track row identities/generations or compare cached row data as documented by Ghostty. Do **not invent native capabilities** or claim exact row-level damage detection without implementing it.

`RenderState.update()` must use actual `ghostty_render_state_new`, `ghostty_render_state_update`, `ghostty_render_state_get`, `ghostty_render_state_free` API patterns (check pinned signatures). The native render state is reusable, **not** reconstructed for each frame.

### Row and cell model

Provide a **friendly path** and a **hot path**:

```java
String text = render.row(0).text();
var cell = render.row(0).cell(5);
int cp = cell.codePoint();

render.forEachRow(row -> row.forEachCell(cell -> {
    // inspect cell without per-frame full-grid materialization
}));
```

Suggested facade types (refine from actual data): `TerminalRow`, `TerminalCell`, `CellStyle`, `TerminalColor`, `Cursor`.

**Requirements:**

- Preserve Unicode grapheme clusters, combining code points, wide/spacer cells, underline attributes, truecolor/palette colors, hyperlinks where upstream exposes them.
- `row.text()` returns owned immutable Java text.
- Borrowed row/cell views are valid only until the corresponding render-state update/close; generation checks throw for stale high-level views.
- Avoid one Java object per cell per frame in the hot path. Reusable cursor/visitor views or primitive accessor patterns are acceptable; explain tradeoffs.
- Do not reinterpret `MemorySegment` as stable across updates. Java scope validity is not sufficient to enforce Ghostty's own invalidation semantics.

### Input and terminal effects (phase 2)

- Expose Ghostty's existing key/mouse/paste/focus encoder APIs when verified against headers.
- Native protocol responses must reach user-provided callbacks/byte sinks so they can go back to the host/PTY. The Java library never writes directly to a shell.
- Prefer a small effects or output-sink interface with typed callbacks only for verified native features.
- Upcalls must catch Java exceptions before crossing the native boundary; report or queue them for Java handling.
- Callback reentrancy rules must be documented.
- Do not invent effects such as `titleChanged()` unless their native support and notification semantics are verified. Poll state where Ghostty offers only state getters.

### Kitty graphics and animation (phase 2)

- Expose image placements (screen position, source rect, layers, z-index), image storage, decoded pixels, pixel formats, image IDs, generation counters, and native animation tick scheduling.
- Keep image storage distinct from render placement state.
- Return borrowed pixel `MemorySegment` only through a clearly bounded scope; copy into owned storage when pixels must outlive terminal mutation. Verify exact native lifetime restrictions.
- No `BufferedImage`, JavaFX `Image`, texture abstraction, or PNG re-encoding in the core library.
- Differentiate image-storage generations from render-placement generations.

## 5. Native loading, versioning, and ABI

- Use Java 25 FFM stable API; no JNI required unless a specifically documented blocker exists.
- Generate downcall handles using the pinned headers. Check C calling conventions and by-value structs/unions on supported architectures.
- Native library resolution priority: (1) explicit property `ghostty.vt.library`, (2) system library if explicitly enabled/available, (3) bundled platform binary.
- Do not load native code solely for OS/arch discovery; platform mapping in Java.
- Verify native version and ABI compatibility before creating native handles. Fail with a human-readable exception specifying native path, expected vs actual version, OS, arch, and required Java native-access flag.
- On JDKs requiring it, document `--enable-native-access=<module-name>` (or `ALL-UNNAMED` on classpath). Do not silently bypass native-access warnings.
- Pin tested Ghostty commit and document its version/ABI compatibility.
- Native artifacts must be reproducibly built, include hashes and a license/notice review, and have CI checks for loading and a smoke test on each platform.
- Never download binaries implicitly at runtime.

## 6. Threading and lifetime model

**Initial contract: one owner thread / externally serialized terminal mutation.** Don't claim thread safety Ghostty doesn't provide.

- All `write`, `resize`, native effects, image animation updates, and terminal closure must be serialized.
- `RenderState.update()` accesses the live terminal and must serialize with mutation.
- Captured render-state data may be read independently after update only in accordance with Ghostty's rules; **do not update or close a render state while anyone is reading its borrowed views**.
- An FFM `MemorySegment` is not a lifetime extension for native-owned buffers.
- The Java API must define ownership for every handle: terminal, render state, iterator, graphics handle, callback userdata, optional native allocator.
- Use confined/shared FFM arenas intentionally; do not use `Arena.global()` for terminal-owned allocations or upcall stubs with bounded lifetime.
- Native close order must prevent use-after-free: close render iterators/state appropriately, then terminal, and release callbacks after native calls can no longer invoke them.
- A Java `Cleaner` may provide a warning or best-effort fallback, but deterministic `AutoCloseable` remains mandatory.
- Provide a specific unit test for stale views and post-close operations.

## 7. Implementation phases / milestones

### M0 — Verify and bootstrap (required)

- Pin upstream commit, read relevant headers and examples, verify license and supported ABI.
- Select a working `jextract` version and generate a trial binding for a small subset of VT headers.
- Set up Maven modules, GitHub Actions matrix skeleton and Java 25 compilation.
- Build or obtain a locally built `libghostty-vt` matching the pinned revision.
- Write `docs/api-notes.md` recording exact verified C functions, result codes, pointer ownership, and relevant threading contracts.

**Exit:** `mvn verify` succeeds for bootstrap modules; native library can be loaded on primary developer platform.

### M1 — Minimal end-to-end library (first shippable slice)

- Full raw FFM binding generation for the pinned public VT API (not merely the functions needed by the facade).
- Native loader and version/ABI diagnostics.
- High-level create/write/resize/close.
- RenderState create/update/read cursor/rows/cells/colors/close using native APIs.
- Scoped raw native handle access.
- Runnable `examples/ansi-stream` plus `examples/raw-ffm` showing the same output through both layers.
- Tests: ASCII, 24-bit color, fragmented VT sequences, fragmented UTF-8, wrapping, resize, close/idempotence, stale views, invalid dimensions, and native error propagation.

**Exit:** On macOS ARM64, `mvn verify` passes and a user can run a one-command example with no PTY or UI library.

### M2 — Host integration and high-performance rendering

- Implement native effects/protocol response callbacks and verified input encoder support.
- Refine damage reporting (NONE/PARTIAL/FULL, row-level when valid) and low-allocation visitor path.
- Implement scrollback viewing support based on native APIs, without copying the entire history to Java.
- Add `render-damage` example and a simple microbenchmark that reports allocations and elapsed time; do not make unsupported performance claims.

**Exit:** A consumer can drive an interactive CLI/PTY transport from its own code and update a renderer efficiently using pull-based state.

### M3 — Kitty graphics and animation

- Expose image placements, image storage, pixel formats and borrowed pixel lifetimes.
- Track image generation and render placement generation separately.
- Drive animation using Ghostty's tick/deadline APIs as exposed by the pinned version.
- Add a no-UI graphics fixture test and optional sample renderer in a separate examples module only.

**Exit:** Animated Kitty image frames are observable through Java and can be consumed without decoding images a second time.

### M4 — Portable release

- Native build CI for macOS ARM64/x86-64, Linux ARM64/x86-64 and Windows x86-64, with explicit exclusions for unsupported combinations.
- Smoke test native loading and terminal output on every supported target.
- Add SPDX/license/notice metadata, reproducible build instructions, checksums, source JARs, javadocs, Maven Central release setup (when groupId ownership is confirmed).
- Document API compatibility and native upgrade policy.

**Exit:** A Java consumer can add a normal Maven dependency and load a supported native binary without a local Zig toolchain.

## 8. Representative user-facing examples

### Example A — Minimal text capture

```java
try (GhosttyTerminal t = GhosttyTerminal.create(80, 24);
     RenderState r = t.createRenderState()) {
    t.write("Hello \u001b[32mGhostty\u001b[0m!");
    r.update();
    System.out.println(r.row(0).text());
}
```

### Example B — Raw escape hatch

```java
try (GhosttyTerminal t = GhosttyTerminal.create(80, 24)) {
    t.withNativeHandle(nativeHandle -> {
        // Call generated FFM wrapper functions here.
        // Use the exact names and parameter conventions emitted by jextract.
        // Example should be filled in with a REAL verified function, not pseudocode.
    });
}
```

The final agent implementation **must replace** this placeholder with a compiled and tested raw FFM example that reads an actual native state value, demonstrating that the low-level module is usable by third parties.

### Example C — Host replies

The final implementation must show a verified terminal query producing response bytes delivered to a Java sink, with a test asserting expected behavior. Do not hardcode expected native callback names until checked against the pinned C API.

## 9. Tests / acceptance matrix

| Area | Required assertion |
|---|---|
| Build | Fresh checkout builds with documented JDK and native toolchain |
| Raw FFM | Public C API binding compiles and a direct call succeeds |
| Streaming | Split escape sequences across arbitrary write boundaries work |
| Unicode | Split UTF-8, combining glyphs and wide cells are correct |
| Styling | ANSI 16/256/truecolor and SGR attributes mapped correctly |
| Geometry | Resize and screen dimensions match native behavior |
| Render | Captured frame reflects writes; dirty states update correctly |
| Lifetime | Closed handles, stale views, double close behave safely |
| Callbacks | Response bytes propagate; exceptions cannot escape into C |
| Graphics | Pixel data and placement generation behavior match native contract |
| Compatibility | ABI mismatch fails early with useful diagnostics |
| Packaging | Supported OS/arch artifacts load and run basic smoke test |
| No UI dependencies | `mvn dependency:tree` for core contains no graphical/PTY stack |

**Required performance observation, not a fixed numerical SLA:** Measure processing a representative ANSI log and repeated render captures. Check that the hot path does not allocate an entire object graph proportional to `(rows × columns)` on each update. Record benchmark environment and results.

## 10. Risks / safeguards

1. **C API evolves:** pin a revision, regenerate from headers, test compatibility and include a native-version check.
2. **jextract header complexity:** test transitive includes, macros and platform structs early; if needed, build a documented input umbrella header or jextract config rather than silently omitting functions.
3. **Unclear damage semantics:** Ghostty has dirty and row identity mechanisms; implement accurate Java damage from their documented meaning instead of assuming a native dirty-row array exists.
4. **Borrowed memory misuse:** explicit generation/lifetime checks for facade views; raw APIs visibly unsafe.
5. **Callback threading/reentrancy:** keep native callback scope alive, catch exceptions at upcall boundary, document synchronous versus deferred notifications.
6. **Native distributions and OS ABI differences:** CI test all claimed targets; don't publish untested platform artifacts.
7. **Upstream license and branding:** confirm license/attribution; independent project branding must not imply official Ghostty endorsement.
8. **Scope creep:** keep transport, UI, and protocol abstraction frameworks out of v0.1.

## 11. Documentation expectations

The README should answer in under a minute:

- What does `ghostty-vt-java` do? What doesn't it do?
- What JDK and command-line flags are needed?
- How do I install it with Maven/Gradle?
- How do I write bytes and inspect a row?
- How do I use the raw bindings?
- How are native binaries selected?
- When can a borrowed row, cell, image or handle no longer be used?
- How do I give terminal response bytes back to a PTY?
- How is this different from GhosttyFX and IntelliJ's terminal emulator?

Include source links to the pinned upstream version, regeneration instructions, test commands, and a platform support table with evidence.

## 12. Definition of done

**M1 is the mandatory first completion target.** A successful coding-agent run ends with:

1. Working source tree with build/test files and generated bindings.
2. Executable text-capture example and direct low-level FFM example.
3. Correct ownership and native loader documentation.
4. Passing tests on the available platform.
5. `IMPLEMENTATION_STATUS.md` documenting actual changes, exact commands and results, native revision, known defects, and outstanding M2–M4 tasks.

Do not declare M2–M4 complete without tests. If build tooling or native artifacts block progress, deliver the maximum working subset and document the exact failing command/output rather than replacing implementation with a design discussion.

## 13. Optional later extensions (not M1 blockers)

- Backend-neutral adapter for Tamboui and other TUI toolkits, in a separate repository/module.
- Direct, independent parser/encoder wrappers that do not construct a full terminal, where the native C API supports them.
- Binary terminal snapshot/restore bindings (`snapshot.h`) distinct from render-state capture.
- External PTY integration example using an optional dependency.
- JBang installation/example scripts.
- Native-image compatibility experiments and alternate native loading strategies.

---

**Architectural test:** If a downstream Java developer can use an unwrapped Ghostty C feature by importing `ghostty-vt-ffm`, while a beginner can render ANSI text with about ten lines of Java and without JavaFX/Kotlin/PTY dependencies, the library has the right boundaries.

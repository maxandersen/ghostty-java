# Architecture

```
your code ──► ghostty-vt (facade, hand-written)  ──► ghostty-vt-ffm ──► libghostty-vt (C)
         └──────────────────────────────────────►  (generated + loader)    ▲
                                                                          ghostty-vt-natives
                                                                          (prebuilt, per classifier)
```

| Module | Contents | Depends on |
|---|---|---|
| [`ghostty-vt-ffm`](../core/ffm/) | `…ffm.generated`: jextract output for **all** of `include/ghostty/vt.h` (209 functions). `…ffm`: `GhosttyLibrary` (loader + version check), `GhosttyPlatform`, `GhosttyInline` (inline helpers jextract can't bind). | nothing |
| [`ghostty-vt`](../core/vt/) | `GhosttyTerminal`, `RenderState`, `TerminalRow`/`CellView`/`TerminalCell`, `TerminalEffects`, `Scrollback`, `TerminalInput`, `KittyGraphics`. | `ghostty-vt-ffm` (`requires transitive`) |
| [`ghostty-vt-natives`](../core/natives/) | `ghostty-vt-natives/<classifier>/<lib>` + `.sha256` + build properties. | nothing |
| [`ghostty-terminal`](../terminal/common/) | Shell status, links, themes, Kitty PNG and placements. | `ghostty-vt`, optional `java.desktop` for PNG |
| [`ghostty-pty`](../terminal/pty/) | Local process, terminal, I/O and sizing. | `ghostty-terminal`, Pty4J |
| [`ghostty-javafx`](../terminal/javafx/) | Optional JavaFX view, keyboard and mouse adapters. | `ghostty-terminal`, JavaFX graphics |
| [`ghostty-tamboui`](../terminal/tamboui/) | Optional [terminal widget](tamboui.md) and input handling. | `ghostty-terminal`, `tamboui-tui`, optional Toolkit and `ghostty-pty` for `TerminalElement` |
| [`ghostty-swing`](../terminal/swing/) | Optional Java2D renderer and Swing view (POC). | `ghostty-terminal`, `java.desktop` |
| [`examples`](../examples/src/main/examples/) | Standalone JBang examples compiled together by Maven. Not published. | |

## Packages and modules

| Package | JPMS module | Contents |
|---|---|---|
| `dk.xam.ghostty.vt` | `dk.xam.ghostty.vt` | facade |
| `dk.xam.ghostty.terminal` | `dk.xam.ghostty.terminal` | shared features |
| `dk.xam.ghostty.pty` | `dk.xam.ghostty.pty` | local sessions |
| `dk.xam.ghostty.javafx` | `dk.xam.ghostty.javafx` | optional frontend |
| `dk.xam.ghostty.swing` | `dk.xam.ghostty.swing` | optional Swing frontend (POC) |
| `dk.xam.ghostty.tamboui` | `dk.xam.ghostty.tamboui` | optional TamboUI frontend (POC) |
| `dk.xam.ghostty.vt.ffm` | `dk.xam.ghostty.vt.ffm` | loader, platform mapping, inline helpers |
| `dk.xam.ghostty.vt.ffm.generated` | `dk.xam.ghostty.vt.ffm` | jextract output (do not edit) |

`dk.xam.ghostty` is the base; `vt` names the upstream library (libghostty-vt) so bindings for
other Ghostty libraries can live beside it. The natives jar has no packages (resources under the
non-package directory `ghostty-vt-natives/`) and the automatic module name
`dk.xam.ghostty.vt.natives`.

Design rules followed:

* **No parallel ABI.** The only hand-written libghostty declarations are two bootstrap downcalls in
  `GhosttyLibrary` (`ghostty_build_info`, `ghostty_version`) needed to verify the library before the
  generated classes initialize; a test asserts their key values equal the generated constants.
  Generation routes symbol lookup through `GhosttyLibrary.symbolLookup()` and selects
  the JVM's `size_t` layout for the [shared 64-bit bindings](compatibility.md). No C shim.
* **No Java screen model.** Rows/cells are read on demand from the native render state.
* **Escape hatch everywhere.** `withNativeHandle` on terminal and render state; the raw module is a
  normal public API.
* **Accessors, not a god class**: `effects()`, `scrollback()`, `input()`, `graphics()`, `search()`.

## Who owns a terminal?

`GhosttyTerminal` emulates a byte stream. It doesn't start a process, own a window or know
which transport supplied the bytes. Keep JavaFX, PTYs, Valp and application frameworks out
of `ghostty-vt`. The [TamboUI widget](tamboui.md) and [Swing view](swing.md) use the same
facade as JavaFX without depending on it.

The terminal owns the state. The session owns the connection. The view owns the presentation.
The host can manage its own transport or use [PtySession](../terminal/README.md#local-sessions). A local shell, a zmx attachment and a Rex stream
can use the same view. Detaching a client must not kill a durable session. Keep pty4j as a
supported path for Windows ConPTY (including `cmd.exe`, PowerShell and `wsl.exe`) and Unix.
A JVM running inside WSL uses a Linux PTY. Any faster Unix reader should be optional and
measured against pty4j, not a prerequisite for running the emulator.

`TerminalView` owns its canvas and `RenderState`. Closing the view releases those resources,
not the model. A host can drop an off-screen view and attach a fresh one later. Use one
active renderer per terminal for now. If a frontend needs data the public facade lacks,
add it there rather than reading native handles or reflecting into private fields. The
[benchmark](../benchmarks/README.md) probes a pinned third-party widget, not our view.
JavaFX Prism acceleration isn't Ghostty's native GPU renderer; see [rendering](rendering.md).

## Output must not wait for a frame

The transport reader calls `write` as bytes arrive. Route protocol replies to the writer
without blocking or re-entering the model in a native callback. Signal that the display
needs refreshing. On a pulse the FX thread takes the latest render state and paints dirty
rows. Coalesce paints, never bytes. `RenderState.update()` serializes with writes; the
renderer can then traverse the snapshot while ingestion continues. Don't retain borrowed
cells across updates. See [ownership](ownership.md).

For synchronized output (DEC 2026), use `RenderState.updateIfReady()` for presentation.
It checks the hold under the same terminal lock as capture. A false result leaves
the previous snapshot and dirty state alone. The native callback only records when
a hold begins or ends: never draw, queue a frame or pause the reader there. A burst
of complete updates can therefore cost a single paint. The view publishes the latest
state it can capture outside a hold, not every intermediate completed frame.

`TerminalView.refresh()` retries deferred captures on FX pulses. After one second
a missing release no longer blocks presentation. Resize and reset end the hold.
At EOF call `view.finishOutput()` (or unconditional `RenderState.update()` for
a custom renderer). Neither timeout nor EOF injects bytes into the input stream.

In the Valp pilot a queue of 32 roughly 1 KiB reads drained every 10 ms limited throughput
to about 3 MiB/s. Moving parsing to the reader reduced median `vtebench` medium-cell write
time from 330 to 13 ms at 80×24. An unbounded queue can hide the same bottleneck by growing
memory. Measure PTY throughput, render submission, visible pulse intervals and retained
resources separately. Record the workload, grid and before/after numbers with each change.

## Native and Java releases

Keep pinned native builds, checksums and binding regeneration separate from Java-only
changes. The distribution goal is a clean JDK 25 and Maven build using verified native
artifacts, without Zig or jextract. For now a checkout still needs a staged host library;
see [native build](native-build.md). Verify the ABI on each platform, especially Windows
LLP64, rather than assuming Unix bindings work everywhere.

## Hot path

`RenderState` owns one native render state, one row iterator and one row-cells handle, plus fixed
scratch segments. `forEachRow`/`forEachCell` move native cursors forward (seeking backwards
repopulates the iterator) and hand out one reused `CellView`. Measured: ~0.3 bytes allocated per
cell per frame for a 120×40 traversal reading 4 primitives/cell (one small `TerminalRow` per row);
enforced by `HotPathAllocationTest`. `row.text()`, `cell(x)`, `style()` and `toCell()` allocate by
design (owned values).

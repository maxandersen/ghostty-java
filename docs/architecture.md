# Architecture

```
your code ──► ghostty-vt (facade, hand-written)  ──► ghostty-vt-ffm ──► libghostty-vt (C)
         └──────────────────────────────────────►  (generated + loader)    ▲
                                                                          ghostty-vt-natives
                                                                          (prebuilt, per classifier)
```

| Module | Contents | Depends on |
|---|---|---|
| `ghostty-vt-ffm` | `…ffm.generated`: jextract output for **all** of `include/ghostty/vt.h` (209 functions). `…ffm`: `GhosttyLibrary` (loader + version check), `GhosttyPlatform`, `GhosttyInline` (inline helpers jextract can't bind). | nothing |
| `ghostty-vt` | `GhosttyTerminal`, `RenderState`, `TerminalRow`/`CellView`/`TerminalCell`, `TerminalEffects`, `Scrollback`, `TerminalInput`, `KittyGraphics`. | `ghostty-vt-ffm` (`requires transitive`) |
| `ghostty-vt-natives` | `ghostty-vt-natives/<classifier>/<lib>` + `.sha256` + build properties. | nothing |
| `examples/*` | smoke, ansi-stream, raw-ffm, render-damage, kitty-images. Not published. | |

## Packages and modules

| Package | JPMS module | Contents |
|---|---|---|
| `dk.xam.ghostty.vt` | `dk.xam.ghostty.vt` | facade |
| `dk.xam.ghostty.vt.ffm` | `dk.xam.ghostty.vt.ffm` | loader, platform mapping, inline helpers |
| `dk.xam.ghostty.vt.ffm.generated` | `dk.xam.ghostty.vt.ffm` | jextract output (do not edit) |

`dk.xam.ghostty` is the base; `vt` names the upstream library (libghostty-vt) so bindings for
other Ghostty libraries can live beside it. The natives jar has no packages (resources under the
non-package directory `ghostty-vt-natives/`) and the automatic module name
`dk.xam.ghostty.vt.natives`.

Design rules followed:

* **No parallel ABI.** The only hand-written native declarations are two bootstrap downcalls in
  `GhosttyLibrary` (`ghostty_build_info`, `ghostty_version`) needed to verify the library before the
  generated classes initialize; a test asserts their key values equal the generated constants.
  Generated code is post-processed in exactly one way: its `SYMBOL_LOOKUP` comes from
  `GhosttyLibrary.symbolLookup()`. No C shim.
* **No Java screen model.** Rows/cells are read on demand from the native render state.
* **Escape hatch everywhere.** `withNativeHandle` on terminal and render state; the raw module is a
  normal public API.
* **Accessors, not a god class**: `effects()`, `scrollback()`, `input()`, `graphics()`.

## Hot path

`RenderState` owns one native render state, one row iterator and one row-cells handle, plus fixed
scratch segments. `forEachRow`/`forEachCell` move native cursors forward (seeking backwards
repopulates the iterator) and hand out one reused `CellView`. Measured: ~0.3 bytes allocated per
cell per frame for a 120×40 traversal reading 4 primitives/cell (one small `TerminalRow` per row);
enforced by `HotPathAllocationTest`. `row.text()`, `cell(x)`, `style()` and `toCell()` allocate by
design (owned values).

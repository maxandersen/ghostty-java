# libghostty-vt C API notes (verified)

Pinned: `vt-1.0.1` = `108cacb17ed8990840cd14abfce43d8ed8503ca1` (header version 1.0.1, runtime
`ghostty_version()` = `"1.0.1"`). Everything below was read from `include/ghostty/vt/**` at that
commit and, where marked ✔, exercised by a test in this repository.

## Surface

* Umbrella header `ghostty/vt.h` includes 31 headers (+ `key/{event,encoder}.h`,
  `mouse/{event,encoder}.h`). 214 `GHOSTTY_API` functions are declared; 209 are exported by the
  native build; the other 5 (`ghostty_wasm_*`) are inside `#ifdef __wasm__`. `check-abi.sh`
  verifies "declared (non-wasm) ⊆ exported" ✔.
* jextract generates all 209 functions, all structs/unions/callback typedefs and all
  object-like macros/enum constants ✔. Not generated (no symbol / function-like macro):
  `ghostty_mode_new/_value/_ansi` (`static inline`, modes.h) and therefore all `GHOSTTY_MODE_*`
  macros; `GHOSTTY_STYLE_UNDERLINE()`, `GHOSTTY_INIT_SIZED()`, palette-mask macros. Java
  equivalents: `GhosttyInline`, `TerminalMode`; `ghostty_sized_init()` is a real exported
  function for sized structs.
* Opaque `*Impl` structs are skipped by jextract (expected — handles are `MemorySegment`s).
* Handle typedefs such as `GhosttyTerminal` become `static final AddressLayout` **fields** of
  `GhosttyVt`. A `import static ...GhosttyVt.*;` therefore *shadows* the facade class
  `GhosttyTerminal` in expressions (`GhosttyTerminal.create(...)` fails to compile). Import the
  needed raw members explicitly when mixing layers.

## Result codes (`types.h`)

`SUCCESS 0`, `OUT_OF_MEMORY -1`, `INVALID_VALUE -2`, `OUT_OF_SPACE -3`, `NO_VALUE -4`,
`IO_ERROR -5`, `LIMIT_EXCEEDED -6`, `REJECTED -7`, `UNSUPPORTED -8` (unknown key / feature compiled
out). Mapped by `GhosttyResult`; non-zero → `GhosttyException` ✔ (e.g. unknown mode → `-2`).
`ghostty_terminal_vt_write` never fails (input is untrusted by design).

## Versioning (`version.h`, `build_info.h`)

Compatible iff library major == header major and library ≥ headers.
`ghostty_build_info(GHOSTTY_BUILD_INFO_VERSION_MAJOR=6/MINOR=7/PATCH=8, size_t*)` is used by the
loader *before* any generated class initializes ✔ (mismatch test uses a fake 2.0.0 library ✔).

## Terminal (`terminal.h`)

| Function | Notes |
|---|---|
| `ghostty_terminal_new(alloc, GhosttyTerminal*, u16 cols, u16 rows)` | NULL allocator = default. 0 cols → error ✔ |
| `ghostty_terminal_free(t)` | NULL ok. After this no callbacks fire. |
| `ghostty_terminal_vt_write(t, u8*, len)` | parser state persists across calls (split CSI/OSC/UTF-8 ✔) |
| `ghostty_terminal_resize(t, cols, rows, cell_w_px, cell_h_px)` | primary screen reflows ✔; ends synchronized output |
| `ghostty_terminal_get(t, GhosttyTerminalData, out)` | `TITLE`/`PWD` are borrowed `GhosttyString` valid until next mutating call — copied immediately ✔ |
| `ghostty_terminal_set(t, GhosttyTerminalOption, value)` | callbacks: pass the function pointer itself; values: pointer to value; NULL restores default ✔ |
| `ghostty_terminal_scroll_viewport(t, GhosttyTerminalScrollViewport)` | **by-value tagged union** — works through FFM on aarch64 and x86_64 ✔ |
| `ghostty_terminal_grid_ref` + `ghostty_grid_ref_hyperlink_uri` | OSC 8 URI lookup ✔ |

**Callbacks** (`GHOSTTY_TERMINAL_OPT_*`): synchronous, on the thread calling `vt_write`. They must
not call `vt_write`/`vt_write_until` on the same terminal (“not reentrant, nothing checks”); reading
(e.g. `GHOSTTY_TERMINAL_DATA_TITLE` inside `TITLE_CHANGED`) is allowed ✔. Wrapped: `WRITE_PTY` ✔,
`BELL` ✔, `TITLE_CHANGED` ✔, `PWD_CHANGED` ✔, `PROGRAM_STATUS`, `PROGRESS_REPORT` and `SEMANTIC_PROMPT`. Raw only: clipboard read/write, enquiry, XTVERSION,
color scheme, device attributes, desktop notification, reset, resize-window, unknown sequence. The facade uses render hold and size reports internally.

## Render state (`render.h`)

* Lifecycle: `ghostty_render_state_new/free`, `_row_iterator_new/free`, `_row_cells_new/free`,
  `_image_iterator_new/free`. All reusable across frames.
* `ghostty_render_state_update(state, terminal)` is the only call touching the terminal
  (`begin_update`/`end_update` split exists for lock-holders).
* **Populating iterators**: `ghostty_render_state_get(state, ROW_ITERATOR, &row_iter)` and
  `ghostty_render_state_row_get(row_iter, ROW_DATA_CELLS, &cells)` take a *pointer to the existing
  handle*; they fill it, they don't allocate ✔. Row/cell data is only valid until the next update.
* **Dirty tracking**: global `DIRTY` ∈ {FALSE, PARTIAL, FULL}; per-row `ROW_DATA_DIRTY` bool;
  `ghostty_render_state_row_iterator_next_dirty(it, &y)` yields exactly the rows to redraw (all
  rows when FULL). There is **no native dirty-row array**; `RenderDamage.Rows` is built from
  `next_dirty` ✔. Dirty flags persist until `ghostty_render_state_clean()`; without clean, damage
  accumulates across updates (observed `Rows[0, 1, 4]`) ✔.
* Row identity: `ROW_DATA_ID` (`GhosttyRenderStateRowId`, 2×u64, equality only) follows rows as
  they scroll ✔.
* Cells: `GRAPHEMES_UTF8` (GhosttyBuffer; OUT_OF_SPACE + required len), `GRAPHEMES_BUF`
  (GhosttyCodepointBuffer), `STYLE` (GhosttyStyle), `FG_COLOR`/`BG_COLOR` (resolved RGB or
  `NO_VALUE` = default), `RAW` (GhosttyCell u64 → `ghostty_cell_get(cell, WIDE|CODEPOINT|…)`) ✔.
* Sized structs (`GhosttyRenderStateCursor`, `…Colors`) need `size` set first ✔.

### Observed behaviour not obvious from the headers

1. **Default colors.** `RenderState` `background`/`foreground` are copied from the terminal only
   when *both* have a value (`src/terminal/render.zig`, “caller set their own configured defaults”).
   With no defaults, an OSC 11 alone leaves render-state colors at black ✔. Call
   `GhosttyTerminal.setDefaultColors(...)`.
2. **Color changes are not damage.** After `clean()`, an OSC 11 background change updates
   `colors()` but `DIRTY` stays `FALSE` ✔ (palette changes via OSC 4 do report FULL ✔). Renderers
   should compare `colors()` per frame. Possibly an upstream bug — not reported yet.
3. **Kitty graphics are off by default**: with no `KITTY_IMAGE_STORAGE_LIMIT`, transmitted images
   produce no placements ✔.
4. `ESC[?1049h` saves the cursor but keeps its column, so text written right after appears at the
   old column ✔ (standard xterm behaviour; noted because it surprised a test).

## Kitty graphics (`kitty_graphics.h`)

* Storage handle: `ghostty_terminal_get(t, DATA_KITTY_GRAPHICS, &g)` — borrowed until next
  mutating call. `ghostty_kitty_graphics_image(g, id)` → borrowed image handle (same rule).
* `IMAGE_DATA_PIXELS` → `GhosttyString` of fully decoded pixels in `IMAGE_DATA_FORMAT`
  (PNG/zlib decoded at transmission; PNG needs `KittyGraphics.installPngDecoder` at startup, e.g. `KittyPng.install()` in `ghostty-terminal`).
* Three different generations: storage (`KITTY_GRAPHICS_DATA_GENERATION`: send/place/delete),
  per-image (`IMAGE_DATA_GENERATION`: pixel/frame changes), render placements
  (`RENDER_STATE_DATA_IMAGE_PLACEMENTS_GENERATION`: list changed, incl. scrolling) ✔.
* `ghostty_kitty_graphics_animation_tick(g, now_ms, &next_ms)` → `SUCCESS` + absolute next time,
  or `NO_VALUE` when nothing plays; invalidates image handles ✔.

## Input (`key/*.h`, `mouse/*.h`, `focus.h`, `paste.h`)

* Key/mouse: create encoder + event once, `*_encoder_set_from_terminal()` before encoding to pick
  up DECCKM/Kitty flags/mouse modes ✔. `ghostty_key_event_set_utf8` **borrows** the text (no copy)
  — it must outlive the encode call ✔.
* Encoders follow `OUT_OF_SPACE` + `out_written`=required size ✔.
* `ghostty_paste_encode` **modifies its input in place**; pass a scratch copy ✔.
* `ghostty_focus_encode` encodes regardless of mode 1004; the facade checks the mode ✔.

## Threading

No global thread-safety claims in the headers except: `ghostty_sys_set` is not thread-safe
(call before other threads use the library); `search` APIs document thread-safe reads;
`render_state_end_update` may run while the terminal is being modified. This binding therefore
serializes everything per terminal.

## Terminal replies and PTY input

Use your own `enqueueInput(byte[])` to queue replies and keystrokes for the PTY writer:

```java
t.effects().onWritePty(this::enqueueInput);
t.write(ptyOutputChunk); // ESC[6n triggers a cursor position reply before write returns
enqueueInput(t.input().encodeKey(TerminalInput.letter('c', TerminalInput.CTRL)));
```

Callbacks run synchronously inside `write()`; don't write to the same terminal from one (it
throws). Exceptions from callbacks are rethrown from `write()` as `GhosttyCallbackException`.

Register `t.effects().onProgramStatus(report -> ...)` to receive decoded OSC 7501
reports. The immutable report can be queued for another thread. Registration also
enables native support replies through `onWritePty`, in stream order. Pass
`null` to unregister. Leave it unset if a remote terminal already answers.

## Raw bindings

Everything in `include/ghostty/vt.h` is in `dk.xam.ghostty.vt.ffm.generated.GhosttyVt`
(jextract naming kept). Use them on a facade terminal, or on their own:

```java
t.withNativeHandle(h -> {                       // serialized with writes/close; don't leak h
    try (Arena a = Arena.ofConfined()) {
        MemorySegment x = a.allocate(JAVA_SHORT);
        ghostty_terminal_get(h, GHOSTTY_TERMINAL_DATA_CURSOR_X(), x);
    }
});
```

Full raw-only program: [`RawFfm.java`](../examples/src/main/examples/RawFfm.java).
Call `GhosttyLibrary.load()` first for readable load errors. Avoid `import static GhosttyVt.*`
next to the facade: its `GhosttyTerminal` layout field shadows the facade class.

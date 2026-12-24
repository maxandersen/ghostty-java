# Ownership, lifetimes and threading

## Who owns what

| Handle | Created by | Freed by | Notes |
|---|---|---|---|
| native library | `GhosttyLibrary.load()` | never (JVM lifetime, global arena) | |
| `GhosttyTerminal` | `GhosttyTerminal.create` | `close()` (Cleaner is a logged fallback only) | |
| upcall stubs (callbacks) | `effects().onX(...)` | terminal `close()`, **after** `ghostty_terminal_free` | stubs live in the terminal's shared arena; one per callback kind, reused when you swap the Java handler |
| `RenderState` (+ its row iterator, row cells, scratch) | `createRenderState()` | `close()`, or terminal `close()` | independent native object; `update()` and `updateIfReady()` read the terminal |
| key/mouse encoders & events | first `input()` call | terminal `close()` | |
| image iterator | each `forEachImage` call | end of that call | |
| Kitty storage / image handles | looked up per call | — (borrowed) | valid until the next mutating terminal call; never exposed |

Close order inside `GhosttyTerminal.close()`: render states → encoders → `ghostty_terminal_free`
(no callback can fire after this) → arena (upcall stubs, scratch). `close()` is idempotent; every
other method throws `IllegalStateException` afterwards. Closing from inside a callback throws.

## Borrowed vs owned values

| Borrowed (stale after `RenderState.update()`/`close()`) | Owned (keep forever) |
|---|---|
| `TerminalRow` | `String` from `row.text()`, `cellView.text()` |
| `CellView` (also invalid outside the `forEachCell` callback) | `TerminalCell`, `CellStyle`, `TerminalColor` |
| pixels in `KittyGraphics.withPixels` (only inside the callback; read-only; bounded by a closed-on-return arena) | `Cursor`, `RenderColors`, `RowId`, `RenderDamage`, `ImagePlacement`, `KittyImage`, `copyPixels()` |

Staleness is enforced with a generation counter: any use of a stale view throws
`StaleViewException` instead of reading freed or rewritten native memory. A `MemorySegment` is
never treated as a lifetime extension of native-owned memory.

## Threading contract

* libghostty-vt is single-threaded per terminal. The facade serializes all terminal operations
  (write, resize, reset, effects registration, input encoding, graphics, render-state `update()`,
  close) with one `ReentrantLock` per terminal, so a terminal may be used from several threads, but
  there is no parallelism. Tested: writer thread + render thread.
* Give each attached view its own render state. Native updates consume the terminal's dirty rows.
  A view that missed those changes rebuilds its viewport on its next capture, so multiple views
  can cost more than a single incremental renderer.
* After `update()`, reading a render state does not touch the terminal, so a renderer thread may
  read while another thread writes to the terminal. A render state itself is not for concurrent
  readers; its own lock prevents `update()`/`close()` from racing whole-row operations.
* Callbacks run synchronously on the writing thread, inside `write()`. From a callback you may read
  terminal state; `write`/`resize`/`reset`/`close` throw `IllegalStateException` (native code is
  not reentrant). Java exceptions are caught at the upcall boundary and rethrown from `write()` as
  `GhosttyCallbackException` (first one; others suppressed). The rest of the input is still processed.
* `withNativeHandle` runs under the terminal lock; it cannot make arbitrary raw calls safe (don't
  free the handle or re-register facade-managed callbacks).

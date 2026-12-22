# An optional Swing frontend

Deferred idea, not a plan to replace JavaFX in Valp. A Swing host could embed a
Ghostty terminal without adding OpenJFX or starting a second UI toolkit. That
could suit IDE plugins and desktop tools that use Swing today. A desktop JDK
also brings Java2D to Windows ARM64, where JavaFX 27 lacks a native graphics
artifact. Verify that combination before promising support.

## Start with Graphics2D, not a widget

One optional module could depend on `ghostty-vt` and `java.desktop`. Let a
renderer paint into a caller's `Graphics2D`, then put a thin `JComponent`
around it. The same renderer could produce screenshots, thumbnails and
recording frames in a headless JVM. Pin fonts, JDK and rendering hints for
visual tests; don't assume identical pixels across platforms.

Keep escape parsing, scrollback, input protocols and selection semantics in
the shared terminal layer. The frontend translates AWT events, measures text,
paints cells and owns its graphics resources. The host owns the terminal and
transport. Process output independently of the Swing event dispatch thread;
coalesce repaint requests, never terminal bytes.

Start with dirty rows in a `BufferedImage`. Drop the image when hidden and
redraw from the model when shown. A full repaint must also work after resize
or a scale change. Try `copyArea` only if scroll damage is reliable, and
`VolatileImage` only if measurements justify handling surface loss. Avoid
embedding Swing inside JavaFX: two event threads and focus, IME and scaling
bridges would complicate the comparison.

## What would justify it?

Use the [replay harness](../benchmarks/README.md) with the same Pi, Vim, btop
and cat streams, fonts, grids, native build and playback schedule. Compare
JavaFX and Swing at one, four and sixteen active panes. Separate draw time
from completed snapshots and visible cadence. Measure CPU, allocation,
scrolling, resize, memory with 100 hidden views and retention after 1,000
attach/dispose cycles. Check HiDPI text, complex scripts and emoji as well.

No speed or memory advantage is assumed. The architectural test is whether a
second frontend can work without duplicating terminal behavior.

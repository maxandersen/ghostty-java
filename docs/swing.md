# Swing terminal proof of concept

## Run the interactive demo

From the repository root with a desktop JDK 25+, Maven, JBang and the
[host native library](../README.md) in place:

```sh
mvn -B install
jbang examples/src/main/examples/SwingTerminal.java
```

[The demo](../examples/src/main/examples/SwingTerminal.java) uses the installed snapshots.
It starts the default shell in a [PtySession](../terminal/README.md#local-sessions). To choose
another program, append its command and arguments, e.g. `/bin/bash --norc -i`.

Try `stty size` before and after resizing, Up to recall a command, and
`printf '\033[1;4;32mHello\033[0m\n'` for bold underlined green text.
Type `exit` to finish. Closing the window forcibly stops the demo process.

## Embed the view

`ghostty-swing` depends on `ghostty-terminal` and the JDK's `java.desktop`.
The host owns the terminal and transport. For example, given a
`GhosttyTerminal terminal` and a thread-safe `PtyWriter send`:

```java
// Swing event dispatch thread
terminal.effects().onWritePty(send); // replies to terminal queries
var view = new dk.xam.ghostty.swing.TerminalView(terminal, send,
        size -> resizePty(size.columns(), size.rows(), size.widthPx(), size.heightPx()));
frame.add(view);
frame.pack();
frame.setVisible(true);
view.requestFocusInWindow();

// Transport reader thread, for each chunk
terminal.write(buffer, 0, count);
view.repaint();
```

The sizing view fits logical cells and reports physical pixels using the display's
default transform. Its callback gets a `dk.xam.ghostty.terminal.TerminalSize` after
the view resizes the model. For a `PtySession`, pass `session::resizePty`.
Use the two-argument constructor `new TerminalView(terminal, send)` for a passive
view of an existing grid. A second window must not resize the same session.
Keep both callbacks short: input and resize run on the EDT, while query
replies run on the writer thread. Close the view on the EDT to release
its render state, then close the terminal separately when done with it.

`TerminalRenderer` also paints directly into a caller's `Graphics2D` without
a window. It caches dirty rows in a scaled `BufferedImage` and overlays the
cursor. During synchronized output (DEC 2026) it redraws the last complete
frame, including Kitty images. The view retries after a second if the child
goes silent and drops its cache when hidden. A focused view blinks the
cursor when the terminal requests it. The default 16 pt font uses the
[same family preferences as JavaFX](javafx.md#fonts-and-emoji), starting with
JetBrainsMono Nerd Font Mono for file icons. If a glyph is missing, Java2D's
logical Monospaced font can supply it without changing grid dimensions.
Pass a regular `java.awt.Font` as the fourth argument to `new TerminalView(terminal, send, resize, font)`
to choose your own grid font.

## Input and scrollback

- Drag to select, double-click a word or triple-click a line. Drag beyond the
  viewport to extend the selection while scrolling.
- Copy and paste with Cmd+C/V or Ctrl+Shift+C/V. Ctrl+C goes to the child.
  The view asks before sending unsafe pastes. Use `setConfirmUnsafePaste`
  to provide your own confirmation policy.
- Scroll with the wheel, Shift+Page Up/Down or Shift+Home/End. Typing returns
  to the bottom. Hold Shift to select or scroll locally when the child has
  enabled mouse reporting.

Use `view.setSelectionShape(SelectionGesture.Shape.MARGIN)` to copy from the
press column through each line's end, skipping a gutter. Use `RECTANGLE` for
a block or `LINEAR` (default) for ordinary selection. The shape is fixed at
press. `view.setSelectionColors(foreground, background)` takes RGB integers
or -1 for each inverted default. The host chooses the bindings.

Use `view.setOnLink(link -> ...)` for opt-in single-click [OSC 8 metadata](../terminal/README.md#shared-features). No URL is opened automatically.

## Kitty graphics

Run `kitten icat --transfer-mode=stream docs/terminal.png` inside the demo.
It sets PTY pixel dimensions on macOS and Linux, enables a 32 MiB image
store and installs the ImageIO PNG decoder. The decoder lives in `ghostty-terminal` and needs no JavaFX runtime.

For an embedded view, enable storage with `terminal.graphics().setStorageLimit(32L << 20)`
before feeding output. PNG uploads also require a decoder. The renderer supports
RGB/RGBA images, fixed above-text placements and Unicode placeholders.
Relative placements, fixed images behind text and animation scheduling aren't
implemented. The demo targets Unix shells; Windows ARM64 is unverified.

## How to compare it with JavaFX

Use the [replay harness](../benchmarks/README.md) with the same Pi, Vim, btop
and cat streams, fonts, grids, native build and playback schedule. Compare
JavaFX and Swing at one, four and sixteen active panes. Separate draw time
from completed snapshots and visible cadence. Measure CPU, allocation,
scrolling, resize, memory with 100 hidden views and retention after 1,000
attach/dispose cycles. Check HiDPI text, complex scripts and emoji as well.

No speed or memory advantage is assumed. The architectural test is whether a
second frontend can work without duplicating terminal behavior.

# A Ghostty terminal inside TamboUI

`ghostty-tamboui` embeds a live `GhosttyTerminal` inside a [TamboUI](https://github.com/tamboui/tamboui) layout.
The widget renders the screen and translates TamboUI events into bytes for a local
PTY or remote connection. It depends on `ghostty-terminal` and `tamboui-tui` 0.7.0.
For a local command, add `dev.tamboui:tamboui-toolkit:0.7.0` and
`dk.xam.ghostty:ghostty-pty:0.1.0-SNAPSHOT`. [TerminalElement](../terminal/tamboui/README.md)
fits directly into a Toolkit layout. Keep it across frames and close it when
removed. The element owns the PTY and handles input and resizing. Your app
owns the runner and decides what happens when the command exits.

## Rendering Shootout

<picture>
  <source media="(prefers-reduced-motion: reduce)" srcset="shootout.png">
  <img src="shootout.gif" alt="A divider sweeps across one rotating torus, comparing Braille cells with Kitty RGB graphics">
</picture>

[Shootout.java](../examples/src/main/examples/Shootout.java) draws a scene once per frame, then encodes it as ASCII, half blocks, quadrants, sextants, Braille and solid RGB cells. **k** replaces the solid cells with Kitty graphics. Only enable that on a terminal that supports Kitty images. Missing boxes in the sextant panel mean the host font lacks Unicode Symbols for Legacy Computing.

```sh
cd examples/src/main/examples
jbang Shootout.java
jbang Shootout.java --kitty
jbang Shootout.java /path/to/photo.png

# After installing the host snapshots from the repository root:
jbang FxTerminal.java jbang Shootout.java --kitty
jbang SwingTerminal.java jbang Shootout.java --kitty
jbang Inspector.java --kitty jbang Shootout.java --kitty
```

Try **v** to compare Braille and the sixth renderer. Both panels sample the same canvas. Drag horizontally or use **h / l** to move the divider one cell left or right, **H / L** to move by 10% of the width, and **=** to center it. **a** toggles an automatic sweep, even for still images. **Space** pauses both the scene and the sweep. Moving the divider manually stops the sweep. **[** cycles the left renderer and **]** cycles the right. From a maximized panel, **v** uses that renderer on the left.

- **1–6** or click a panel to maximize it. **0** returns to the grid. Drag to rotate the donut or wireframe cube.
- **← / →** or the wheel cycle through the donut, plasma, wireframe cube, Mandelbrot zoom, starfield, fire, sunset, coffee and your optional image. Local images up to 16 megapixels are letterboxed to fit.
- **Space** pauses. **+ / −** change animation speed. **q** or **Esc** exits.
- **c** switches between color and monochrome. **d** applies ordered dithering to ASCII and the dot/block masks. Half blocks and RGB renderers keep their independent samples.
- **i** toggles statistics. Use a larger window to see all counters. The minimum size is 42×13.

**Reading the counters.** Resolution is the sample grid for each visible panel, not the physical display. The source assumes 8×16 pixels per cell and scales down to fit 960×720. The Kitty panel sends its entire visible crop each frame. Text panels only send changed cells. Bytes per frame count the UTF-8 panel payload including cursor moves, color escapes or Base64 image chunks, excluding dashboard text, screen clears and image cleanup. Estimated kB/s multiplies that frame's bytes by the recent application frame rate. Timing measures conversion and encoding, not shared scene generation, terminal I/O or display latency. Expect high bandwidth for animated Kitty graphics, especially when zoomed.

## Playground and Inspector

From the repository root, `cd examples/src/main/examples`. Run the same [Playground](../examples/src/main/examples/Playground.java) directly in your terminal or inside any of the views:

```sh
jbang Playground.java
# The hosts below need the local snapshots from mvn install.
jbang FxTerminal.java jbang Playground.java
jbang SwingTerminal.java jbang Playground.java
jbang TamboTerminal.java jbang Playground.java
jbang Inspector.java --kitty jbang Playground.java
```

Playground only needs Java 25+ and JBang. Try **1** for animated Braille waves, **2** for the indexed palette, **3** for a generated Kitty image. Arrow keys, Tab, wheel and clicks also switch tabs. **Space** pauses animation, **p** toggles OSC 9;4 progress, **q** quits. If your terminal doesn't support Kitty graphics, omit `--kitty` and expect a blank image area.

[Inspector](../examples/src/main/examples/Inspector.java) runs a command or your default shell. Give it about 117 columns and 30 rows for the full display. It hides the sidebar on narrow terminals. Try these inside its shell:

```sh
cd /tmp
false
printf '\\033]8;;demo:hello\\007\\033[1;32mClick me\\033[0m\\033]8;;\\007\\n'
vim
```

Watch the directory and exit status change (requires [shell reports](../terminal/README.md#shell-integration)). Vim switches to the alternate screen. Click a cell to sample the live grid, or Shift+click if the child tracks the mouse and the outer terminal passes it through. The inspector shows the raw OSC 8 target without opening it. Typing returns to the event log and goes to the child. Unsafe pastes are declined. **Ctrl+]** closes the session.

## Try a shell

After a [local build](../README.md#try-it), run the [example](../examples/src/main/examples/TamboTerminal.java) in a terminal:

```sh
jbang examples/src/main/examples/TamboTerminal.java
```

This starts a real shell in your current directory. Run `stty size`, resize the
window and try again. Or launch a full-screen application directly:

```sh
jbang examples/src/main/examples/TamboTerminal.java vim
```

### Split panes

Press **Ctrl+B**, release it, then press a key:

| Key | Action |
|---|---|
| `v` or `%` | Open a shell to the right of the focused pane |
| `s` or `"` | Open a shell below it |
| `o` | Focus the next pane (or click a pane) |
| `z` | Zoom the focused pane or restore the layout |
| `x` | Terminate the focused session (also **Ctrl+]** without a prefix) |
| **Ctrl+B** | Send a literal Ctrl+B to the child |

Each split starts a fresh shell in the demo's working directory, even if the
first pane started Vim. Try splitting right, then splitting the right pane
below. Run `stty size` in each pane to see the grid available to each process.
The cyan border marks the focused pane. Ctrl+C goes to its program.

Use `exit` for a normal shell exit. The neighboring pane expands into the freed
space. Other sessions keep running while zoomed or hidden. The demo ends when
the last pane closes. There is no detach or persistence after the demo exits.

Drag to select text, double-click a word or triple-click a line. Click once to
clear the selection. Drag above or below the pane to scroll through history.
Selection does not write to the clipboard.

The wheel scrolls history. If the child requests mouse reports, hold Shift for
local selection or scrolling, provided the outer terminal forwards those events.

Use the outer terminal's paste shortcut. Ordinary text goes straight to the
focused pane. If libghostty flags a paste as unsafe (even a single trailing
newline can run a command), the pane title asks **Paste? y/N**. Press **y**
to send it or **Esc** to cancel. This check requires the outer terminal to
send bracketed paste events; plain keystrokes can't be distinguished from typing.

For noninteractive playback, `--sample` shows built-in output and `-` reads a
raw byte stream until EOF. Both print the final 48×5 screen inside a panel.

## Kitty graphics

The demo enables native graphics for `TERM=xterm-kitty`, `xterm-ghostty` or
`xterm-rex`, and for `TERM_PROGRAM=ghostty` or `rex`. To opt in on another terminal that supports the
Kitty graphics protocol, run:

```sh
jbang examples/src/main/examples/TamboTerminal.java --kitty
```

Inside a pane, try the same image in two splits:

```sh
kitten icat --transfer-mode=stream docs/terminal.png
```

Use direct transfers, not file paths or shared memory. Each child has its own
32 MiB libghostty image store. The demo installs the same bounded ImageIO PNG
decoder from `ghostty-terminal` as the other views, without loading JavaFX.
The demo reads the enclosing terminal's grid and pixel dimensions from stdout
with `PtySession.hostSize()` on macOS and Linux, at startup and on resize.
It passes the resulting cell size to each child's model and PTY. When the OS
doesn't report pixels or native access is unavailable, the fallback is 8×16.
No escape queries compete with the host's input reader.

For a Toolkit `TerminalElement`, supply the enclosing terminal's measurements
before the first render and again when they change, even if the grid stays the same:

```java
PtySession.hostSize().ifPresent(host -> element.cellPixels(host.cellWidthPx(), host.cellHeightPx()));
```

For your own application, set a storage limit with `terminal.graphics().setStorageLimit(...)`
and set the cell geometry with `terminal.resize(cols, rows, cellWidthPx, cellHeightPx)` before feeding
output. PNG uploads need a [decoder](javafx.md#kitty-images-in-javafx) installed once at startup.
Use one `dk.xam.ghostty.tamboui.KittyOverlay` per view:

```java
try (var images = new KittyOverlay(tui.backend())) {
    // Each frame: draw text first, then present visible images.
    tui.draw(frame -> frame.renderWidget(view, area));
    view.presentImages(images);
    tui.backend().flush();
    // Call images.clear() when hiding the pane.
}
```

The overlay uploads decoded RGB/RGBA pixels using private host IDs. It reuses
uploads when a pane moves and deletes only its own images. It supports fixed
above-text placements and Unicode placeholder runs. Cropping is cell-aligned;
subcell offsets, relative placements, negative fixed layers and animation
scheduling aren't implemented. Plain buffer rendering alone is text-only.

## Low-level widget

Use the [installation instructions](../README.md#install) with `ghostty-tamboui`
instead of `ghostty-vt`. Keep the native library dependency.

```java
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dk.xam.ghostty.tamboui.TerminalWidget;
import dk.xam.ghostty.vt.GhosttyTerminal;

void main() {
    try (var terminal = GhosttyTerminal.create(40, 2);
         var view = new TerminalWidget(terminal)) {
        terminal.write("Loading...\r\033[2KReady");
        var buffer = Buffer.empty(Rect.of(40, 2));
        view.render(buffer.area(), buffer);
        System.out.println(buffer.toAnsiString());
    }
}
```

In a TamboUI draw callback, call `frame.renderWidget(view, area)` instead.
The view clips at the right and bottom edges and clears unused space. It
doesn't resize the terminal. For a live session, resize the terminal and the
remote process together when the available grid changes, before drawing.

## Toolkit element

If your application uses `dev.tamboui:tamboui-toolkit:0.7.0`, wrap the same
widget with the Toolkit adapter. No separate Ghostty element class is needed.

```java
import static dev.tamboui.toolkit.Toolkit.panel;
import static dev.tamboui.toolkit.Toolkit.widget;

// Reuse the view across draws, even if you rebuild the element tree.
var element = panel(" Shell ", widget(view)).rounded();
```

## Wire up a live session

Use the same nonblocking queue for keys and [terminal replies](api-notes.md#terminal-replies-and-pty-input).
Drain it on a writer thread. The example uses a bounded queue so a stalled
child can't grow memory indefinitely.

```java
terminal.effects().onWritePty(this::enqueueInput);

// In the event handler, after the application's own shortcuts:
if (focused && view.handle(event, this::enqueueInput)) requestRedraw();

// In the draw callback:
frame.renderWidget(view, area);
if (focused) view.placeCursor(frame);
```

`handle` returns true for consumed events, including local scrolling and rejected
pastes. For a confirmation UI use `view.handle(event, this::enqueueInput, this::confirmUnsafePaste)`.
Mouse coordinates use the last render area and its cell geometry (1×1 if unspecified).
Key encoding respects the child's application cursor and keyboard modes; the
outer terminal determines which modifiers, repeats and releases reach the host.

Feed output bytes to `terminal.write(...)` and request a redraw. Each draw
paints the visible cells, even into a fresh buffer. During synchronized output
(DEC 2026) the previous frame stays visible. Keep drawing to allow the one-second
timeout, or call `view.finishOutput()` at EOF before the last draw.

Render, route events and close the widget on the UI thread. Closing it releases
the render state, not the terminal or transport. Each attached view needs its
own render state. Selection and scrollback are shared.

For a standalone `TerminalWidget`, route drags and releases to the widget where
the press started, even outside its bounds. Call `view.scrollSelection()` on UI
ticks and redraw when it returns true. Call `view.resetMouse()` on focus loss.
`TerminalElement` handles local drags through Toolkit's drag handler, which
does not supply modifiers in TamboUI 0.7. Use the widget directly for Shift-drag
selection in mouse-reporting applications.

Text, wide cells, colors, selection and common SGR modifiers are supported.
The outer terminal controls glyph widths and blink. Underline variants become
a single underline. Overlines and underline colors aren't forwarded.

### OSC 8 links

Enable mouse capture on the runner and register `.onLink(link -> ...)` on
`TerminalElement` or `TerminalWidget`. A local left click delivers a
`TerminalLink` on release. Dragging selects text instead. If the child
tracks mouse events, use Shift+click. Toolkit 0.7 only delivers presses
to non-draggable elements (a tracking child or a finished session), so
`TerminalElement` handles those link clicks on press.

For plain URLs, register
`widget.links().addMatcher(LinkIndex.URL, m -> preview(m.group()))` or
`element.configureLinks(links -> links.addMatcher(LinkIndex.URL, m -> preview(m.group())))`
before layout. Toggle `.revealLinks(true)` or `.revealLinks(false)` and
redraw. A toggle works even if the outer terminal drops modifier releases.
Inference skips clipped matches. OSC 8 labels can be truncated.

The callback receives the raw OSC 8 target without parsing or classifying it.
Your app decides what to do with it. Nothing opens automatically. See the
[runnable example](../terminal/tamboui/README.md) for a custom `demo:` link.

`label()` joins visible cells with the same target across soft wraps. A clipped
or bounded scan sets `truncated()`. The raw `target()` and label are untrusted;
escape both before displaying them. `column()` and `row()` are zero-based
within the terminal viewport. `modifiers()` reports the click's keyboard modifiers.

## A TamboUI backend is a different direction (not implemented)

Instead of displaying a terminal in TamboUI, a backend could run a TamboUI
application inside Ghostty. Extend TamboUI's `AbstractBackend` so its real
`AnsiCellWriter` translates diffs to ANSI. Buffer raw output until flush, feed it
to a caller-owned GhosttyTerminal, and expose its render state for assertions or
a JavaFX host. Provide bounded, bidirectional input for read/peek, encoded keys,
terminal replies and resize notifications. Don't block or reenter the terminal
inside synchronous native callbacks.

First experiment: render buffer A, apply the actual ANSI diff to B, and compare
the emulated visible cells with B (including wide glyphs, styles and cursor).
This complements TestBackend rather than replacing it. The same backend could
later host an unmodified TamboUI application in Valp without a subprocess.

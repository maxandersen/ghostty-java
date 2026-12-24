# A Ghostty terminal inside TamboUI

`ghostty-tamboui` renders the visible screen of a `GhosttyTerminal` into a
[TamboUI](https://github.com/tamboui/tamboui) buffer. It depends on `ghostty-vt`
and `tamboui-core` 0.7.0. It doesn't need JavaFX, a display server or a PTY.

After a [local build](../README.md#try-it), run the [Toolkit example](../examples/src/main/examples/TamboTerminal.java):

```sh
jbang examples/src/main/examples/TamboTerminal.java
printf 'Building...\r\033[2K\033[32mDone\033[0m\r\n' | jbang examples/src/main/examples/TamboTerminal.java -
```

The example renders a 48×5 terminal inside a rounded panel. With `-` it reads
raw output until EOF and prints the final screen, not the history of updates.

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

## Live sessions

* Feed output bytes to `terminal.write(...)` and request a redraw from the host.
  Each draw captures the terminal and paints all visible cells, even into a fresh buffer.
  During synchronized output (DEC 2026) the previous frame stays visible. Keep
  drawing to allow the one-second timeout, or call `view.finishOutput()` at EOF
  before the last draw.
* The host owns focus and input. Route encoded keys, paste and
  [terminal replies](api-notes.md#terminal-replies-and-pty-input) to your transport.
  A widget doesn't start a shell or intercept outer TUI shortcuts.
* Only the focused pane should set the outer cursor. After rendering, use
  `view.cursor()` if non-null, visible and in the viewport. Add the widget
  origin to its coordinates and check that the result is inside the pane.
* Render and close the widget on the UI thread. Closing it releases the render
  state, not the terminal. Use one active renderer per terminal.

Text, wide cells, colors, selection and common SGR modifiers are supported.
The outer terminal controls glyph widths and blink. Underline variants become
a single underline. Overlines, underline colors, links and Kitty images aren't
forwarded.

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

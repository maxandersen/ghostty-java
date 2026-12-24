# Embed a terminal

Choose the view that fits your application. Each uses the same [terminal core](../core/).

- **[JavaFX](javafx/)** — add a `TerminalView` to a scene. [Embedding guide](../docs/javafx.md) · [Playback example](../examples/src/main/examples/Playback.java)
- **[Swing](swing/)** (experimental) — add a `TerminalView` to a Swing container, or paint into a `Graphics2D`. [Embedding guide](../docs/swing.md) · [Interactive shell](../examples/src/main/examples/SwingTerminal.java)
- **[TamboUI](tamboui/)** (experimental) — use `TerminalElement` to run a command in a layout, or `TerminalWidget` with a session you manage. [Embedding guide](../docs/tamboui.md) · [Split-pane demo](../examples/src/main/examples/TamboTerminal.java)

The views don't own the terminal you pass in. You can close a view and attach another to the same session. `TerminalElement` creates its own terminal and PTY, so closing the element stops its command.

Follow the [local build instructions](../README.md#try-it) to run the demos. To build just one view and its dependencies, run e.g. `mvn -pl terminal/swing -am install` from the repository root after staging the native library.

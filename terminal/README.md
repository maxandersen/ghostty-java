# Embed a terminal

Choose the view that fits your application. Each uses the same [terminal core](../core/).

- **[JavaFX](javafx/)** — add a `TerminalView` to a scene. [Embedding guide](../docs/javafx.md) · [Interactive shell](../examples/src/main/examples/FxTerminal.java) · [Playback example](../examples/src/main/examples/Playback.java)
- **[Swing](swing/)** (experimental) — add a `TerminalView` to a Swing container, or paint into a `Graphics2D`. [Embedding guide](../docs/swing.md) · [Interactive shell](../examples/src/main/examples/SwingTerminal.java)
- **[TamboUI](tamboui/)** (experimental) — use `TerminalElement` to run a command in a layout, or `TerminalWidget` with a session you manage. [Embedding guide](../docs/tamboui.md) · [Split-pane demo](../examples/src/main/examples/TamboTerminal.java)

The views don't own the terminal you pass in. You can close a view and attach another to the same session. `TerminalElement` creates its own terminal and PTY, so closing the element stops its command.

Follow the [local build instructions](../README.md#try-it) to run the demos. To build just one view and its dependencies, run e.g. `mvn -pl terminal/swing -am install` from the repository root after staging the native library.

## Local sessions

Add `dk.xam.ghostty:ghostty-pty` alongside a view and the native package. [PtySession](pty/src/main/java/dk/xam/ghostty/pty/PtySession.java) owns a terminal, a local process and the I/O workers. It sends terminal replies to the child automatically. For example, with Java 25:

```java
import dk.xam.ghostty.pty.PtySession;
import java.util.Map;

void main() throws Exception {
    try (var session = new PtySession(80, 24)) {
        session.start(Map.of("GREETING", "Hello"), "/bin/sh", "-c", "echo $GREETING");
        session.completion().toCompletableFuture().join();
        try (var screen = session.terminal().createRenderState()) {
            screen.update();
            System.out.println(screen.row(0).text());
        }
    }
}
```

Omit the command for the default shell. Attach a view to `session.terminal()`, pass `session::send` as its input sink and use `session.onOutput(...)` to schedule a repaint. Input is queued, not written on the UI thread. Use `offer(bytes)` to handle a full queue instead of throwing. Use `resize(TerminalSize)` for measured cells, `resize(cols, rows)` when cell pixels are unknown (8×16 fallback), or `session::resizePty` when the view already resized the model.

Close views before closing the session. Dispatch cleanup to the host thread, not an I/O callback. On macOS and Linux, enable [native access](../README.md#install) for `dk.xam.ghostty.pty` for PTY pixel sizes and `session.foregroundProcess()`. This returns the **local foreground process group leader**, if available. During SSH that might be `ssh`, not the remote program.

### Attaching more than one view

![MultiView: the same shell keeps running while TamboUI, Swing and JavaFX detach and reattach](../docs/multiview.svg)

Run `jbang examples/src/main/examples/MultiView.java` from the repository root after the local build. Use **F1**, **F2** and **F3** in the host terminal to detach or reattach each view, or click its name. **Ctrl+]** ends the session.

[MultiView.java](../examples/src/main/examples/MultiView.java) keeps the session alive even with no views attached. Each attachment creates a new view on its toolkit thread, using the same `session.terminal()`. Closing the view releases only its render state. The host fans out output notifications and closes the session when the child exits or the user quits.

Drag to select text in one view and see it highlighted in all three. Double-click selects a word, triple-click selects a line, and a single click clears the selection. All views share the grid and scroll position. MultiView uses a fixed grid, lets Swing supply pixel measurements, disables JavaFX auto-resizing and clips the TamboUI view to the available space. Keyboard and mouse input work in all three.

## Shell integration

`PtySession` defaults to `ShellIntegration.AUTO`. On Unix it loads [Ghostty's own scripts](pty/src/main/resources/shell-integration/) for interactive Bash, Zsh and Fish. There's no Ghostty app dependency, runtime download or dotfile edit. The scripts live in a private temporary directory until the session closes.

```java
// Configure your existing session before starting it, e.g. in Swing:
session.shellIntegration(ShellIntegration.AUTO); // or OFF, MANUAL
session.onStatusChanged(status -> SwingUtilities.invokeLater(() -> frame.setTitle(status.cwd())));
session.start(Map.of(), "zsh", "-i");
```

- **AUTO** uses Bash's POSIX `ENV` startup hook, Zsh's `ZDOTDIR` or Fish's vendor configuration. Ghostty's scripts restore the usual startup environment. Prompt boundaries, exit codes, directory changes and titles come from the shell. These scripts don't send command text in OSC 133; a command may appear in the window title instead. The Java host doesn't enable Ghostty's SSH, sudo or PATH features.
- **OFF** leaves shell integration to the inherited environment and your own configuration.
- **MANUAL** sets `GHOSTTY_RESOURCES_DIR` on Unix but doesn't inject hooks. For example, your Bash startup file can source `"$GHOSTTY_RESOURCES_DIR/shell-integration/bash/ghostty.bash"`.

AUTO skips scripts, `-c`, unknown flags, other executables and Apple's patched `/bin/bash` (which ignores the startup hook). On macOS use Zsh or a newer Bash. For TamboUI, set `TerminalElement.shellIntegration(...)` before the first layout. All modes still receive reports from programs that emit them.

Maintainers: [refresh the scripts from a pinned release](../docs/native-build.md#refresh-the-bundled-shell-scripts). The bundled Bash and Zsh scripts have [separate license notices](../NOTICE).

## Shared features

Each view brings in [ghostty-terminal](common/src/main/java/dk/xam/ghostty/terminal/). It doesn't require a local process or a UI toolkit.

- **Shell integration:** `session.status()` exposes title (OSC 0/2), raw working directory (OSC 7), program status (OSC 7501), progress (OSC 9;4) and prompt events (OSC 133). `currentCommand()` and `lastExitCode()` can be null. The shell must send these reports. Nothing is inferred from screen text. Use `session.onStatusChanged(...)` for updates, or `TerminalStatus.observe(terminal, listener)` before feeding your own stream. The latter installs five effect handlers. Both run on the writing thread; schedule UI work and don't mutate the terminal there.
- **Search:** `var search = terminal.search(); long count = search.find("error");` scans the active screen and scrollback, ignoring ASCII case. `search.next()` selects toward older matches and `previous()` toward newer ones. Both wrap and return a zero-based index or -1. Refresh the view after navigation. Repeat `find` after output changes. Scanning holds the terminal lock, so avoid large searches on the UI thread.
- **Themes:** `TerminalTheme.load(path).applyTo(terminal)` reads Ghostty-style `foreground`, `background`, `cursor-color` and `palette = 1=#cc3333` entries. Other settings are ignored. Apply before output: partial themes fill missing colors from current render colors, including OSC overrides. `TerminalFontFamilies.preferred(installed)` shares the default family order across JavaFX and Swing. Font objects and metrics stay with the view.
- **Link discovery:** JavaFX and Swing views and TamboUI widgets expose `links()`. Register `LinkIndex.URL`, `LinkIndex.PATH` or your own regex with `addMatcher`. After rendering, `at(column, row)` tests one cell and `visible()` lists hits in reading order without opening or resolving them. Explicit OSC 8 labels take priority, then the first matching rule. Patterns run on the UI thread. A frame change invalidates hits. See [JavaFX](../docs/javafx.md#links-on-demand), [Swing](../docs/swing.md) and [TamboUI](../docs/tamboui.md#osc-8-links) for reveal controls.
- **OSC 8:** Swing's `setOnLink`, JavaFX's `links().setOnLink` and TamboUI's `TerminalWidget.onTerminalLink` pass the raw target, visible label, clicked cell, modifiers, inclusive bounds and truncation flag. Both label and target are untrusted. Your application decides what to do. Nothing opens automatically.
- **Kitty graphics:** install `dk.xam.ghostty.terminal.KittyPng.install()` once at startup for PNG (requires `java.desktop`). Set `terminal.graphics().setStorageLimit(32L << 20)` before output. The views share placement ordering for virtual and above-text fixed images. Each handles its own rendering, clipping and caching.

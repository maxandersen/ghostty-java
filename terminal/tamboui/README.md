# Ghostty for TamboUI

A terminal emulator widget/element to use with TamboUI backed by libghostty-vt.

STATUS: quick'n'dirty vibe coded. Proof of concept. Might make sense to have in tamboui itself.

### Run an interactive shell with JBang

Run `mvn install` from the repository root to install the local snapshots.
Save this as `MiniShell.java` and run `jbang MiniShell.java` on macOS or Linux.
Type `exit` to return to your original shell.

```java
//JAVA 25+
//DEPS dk.xam.ghostty:ghostty-tamboui:0.1.0-SNAPSHOT
//DEPS dk.xam.ghostty:ghostty-vt-natives:0.1.0-SNAPSHOT
//DEPS dev.tamboui:tamboui-toolkit:0.7.0
//DEPS dev.tamboui:tamboui-jline3-backend:0.7.0
//DEPS dk.xam.ghostty:ghostty-pty:0.1.0-SNAPSHOT
//DEPS org.slf4j:slf4j-nop:2.0.13
//RUNTIME_OPTIONS --enable-native-access=ALL-UNNAMED

import dev.tamboui.toolkit.app.ToolkitRunner;
import dev.tamboui.tui.TuiConfig;
import dk.xam.ghostty.tamboui.TerminalElement;
import java.util.Map;
import static dev.tamboui.toolkit.Toolkit.*;

String title = "Shell";

void main() throws Exception {
    var config = TuiConfig.builder().mouseCapture(true).build();
    try (var app = ToolkitRunner.create(config);
         var shell = new TerminalElement(Map.of("GREETING", "Hello from TamboUI"), "/bin/sh", "-i")
                 .onLink(link -> title = "Clicked: " + link.target())
                 .onExit(app::quit)) {
        app.run(() -> panel(title, shell).rounded());
    }
}
```

Try `echo "$GREETING"` or `stty size` inside the shell. The map overrides inherited
environment variables. Pass the executable and arguments separately.

To test OSC 8 links, run this inside the shell and click the underlined label.
The panel title changes to `Clicked: demo:hello`.

```sh
printf '\033]8;;demo:hello\033\\Click me\033]8;;\033\\\n'
```

For clickable filenames, try `eza --hyperlink=always README.md` or GNU
`ls --hyperlink=always README.md` from the repository root. The example runs
`/bin/sh`, so it doesn't inherit aliases from your interactive shell. macOS
`/bin/ls` doesn't support `--hyperlink`.

`onLink` receives a [TerminalLink](../../docs/tamboui.md#osc-8-links) with the visible
`label()`, raw `target()`, `truncated()`, viewport `column()` and `row()`,
and keyboard `modifiers()`. Both label and target are untrusted. The example
shows the target in the panel title. Nothing opens automatically.

If the child tracks mouse clicks, use Shift+click
(if your outer terminal passes it through).

Create the element **once**, outside the layout callback. It starts the command
at the size of its first layout, follows resizes and handles focused input.
Keep the runner's default ticks enabled so background output appears.
Closing the element stops the child. Omit `.onExit(app::quit)` to leave the
final screen visible while the rest of your app keeps running.

Use `.theme(TerminalTheme.load(path))` to set colors and `.onStatusChanged(status -> title = status.title())` to follow shell reports on the UI thread. See [shared features](../README.md#shared-features).

### Embed a session you manage yourself

[Inspector](../../examples/src/main/examples/Inspector.java) uses [TerminalWidget](../../docs/tamboui.md) to display a child process alongside its terminal state. Run it with [Playground](../../examples/src/main/examples/Playground.java) and press **p** to watch the child's OSC 9;4 reports update the meter and event log.

```sh
cd examples/src/main/examples
jbang Inspector.java jbang Playground.java
```

<picture>
  <source media="(prefers-reduced-motion: reduce)" srcset="../../docs/inspector.png">
  <img src="../../docs/inspector.gif" alt="Playground draws Braille waves while Inspector displays the live progress meter and OSC reports">
</picture>

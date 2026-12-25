# Ghostty for Java

[![CI](https://github.com/maxandersen/ghostty-java/actions/workflows/ci.yml/badge.svg)](https://github.com/maxandersen/ghostty-java/actions/workflows/ci.yml)

Use [Ghostty's terminal engine](https://github.com/ghostty-org/ghostty/tree/vt-1.0.1/include/ghostty/vt) from Java 25+.

- **[Core](core/)** — feed bytes to `ghostty-vt` and inspect the terminal screen from Java. No display required.
- **[Terminal views](terminal/)** — embed a terminal in JavaFX or try the experimental Swing and TamboUI views.
- **[Examples](examples/src/main/examples/)** — run a JBang demo after the [local build](#try-it).

This is an independent project, not affiliated with Ghostty. [Status](IMPLEMENTATION_STATUS.md): 0.1.0-SNAPSHOT, based on libghostty-vt 1.0.1.

## The core library

You can use [libghostty-vt](https://github.com/ghostty-org/ghostty/blob/vt-1.0.1/include/ghostty/vt.h) to build:

- Terminal emulators and multiplexers
- Web terminals and remote sessions
- Session recording and playback
- Test harnesses for TUI apps
- Agents and automation that read what a TUI is showing

[JLine](https://github.com/jline/jline3) and [Aesh](https://github.com/aeshell/aesh) help you build applications that run **in** a terminal.
`ghostty-vt` lets you build **the terminal itself** or inspect what those applications display.
It doesn't launch a shell or manage a PTY.

The [core](core/) contains two Java modules and a native library package:

* **[`ghostty-vt`](core/vt/)** is the Java API. Feed it bytes, inspect the screen, track changes and encode input without allocating native buffers yourself.
* **[`ghostty-vt-ffm`](core/ffm/)** exposes the complete libghostty-vt C API through generated Java 25+ Foreign Function & Memory (FFM) bindings. Use the [raw bindings](docs/api-notes.md#raw-bindings) directly if you want the native types and functions.
* **[`ghostty-vt-natives`](core/natives/)** packages the [native binaries](#how-the-native-binary-is-chosen) for use at runtime.

### Try it with JBang

[Build once locally](#try-it), or use [public snapshots](docs/snapshots.md) with `jbang run --repos=central-portal-snapshots <example.java>`. Run the following [JBang](https://www.jbang.dev/) commands from the repository root after a local build.
Each file in [examples](examples/src/main/examples/) runs on its own. For a quick native library check, run `jbang examples/src/main/examples/Smoke.java`.

```sh
printf 'Downloading 10%%\r\033[2K\033[32mDone\033[0m\r\n' | jbang examples/src/main/examples/AnsiStream.java -
```

[AnsiStream.java](examples/src/main/examples/AnsiStream.java) prints the final 80×24 screen as plain text, then with styles, followed by the cursor position.
Look for `Done` on its own, first plain and then green.

```sh
# Compare the same built-in sample using the Java API and the raw C bindings.
jbang examples/src/main/examples/AnsiStream.java
jbang examples/src/main/examples/RawFfm.java

# Inspect dirty rows and Kitty image placements.
jbang examples/src/main/examples/RenderDamageDemo.java
jbang examples/src/main/examples/KittyImages.java
```

[RawFfm.java](examples/src/main/examples/RawFfm.java) calls the C API directly and prints the same screen text as `AnsiStream.java`. To inspect your own raw output recording, use `jbang examples/src/main/examples/AnsiStream.java session.ansi`.

### Write bytes, read a row

```java
import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.RenderState;

void main() {
    try (GhosttyTerminal t = GhosttyTerminal.create(80, 24);
         RenderState r = t.createRenderState()) {
        t.write("Downloading 10%\r\033[2K\033[32mDone\033[0m\r\n");
        r.update();
        System.out.println(r.row(0).text()); // Done
    }
}
```

Use `r.row(0).cell(0)` to inspect the styled “D”. For raw output, pass a `byte[]` or `MemorySegment` to `write`.

## Terminal views

The core handles the terminal protocol and tracks screen state. It doesn't draw anything. A view renders the screen and translates UI events into terminal input.
All three views share [shell status, themes, links and Kitty graphics](terminal/README.md#shared-features). Add `ghostty-pty` to run a local shell, or supply your own remote connection.

```mermaid
flowchart TD
    FX["JavaFX · TerminalView"] --> Common["ghostty-terminal"]
    T["TamboUI · TerminalWidget"] --> Common
    S["Swing · TerminalView (POC)"] --> Common
    PTY["ghostty-pty · optional local session"] --> Common
    Common --> VT["ghostty-vt · Java API"]
    VT --> FFM["ghostty-vt-ffm · Java 25+ bindings"]
    FFM --> C["libghostty-vt · native engine"]
```

| Integration | What it provides | Status |
|---|---|---|
| [JavaFX 27](#javafx-output-view) | `TerminalView` with keyboard, mouse, selection and paste support | Available in `ghostty-javafx` |
| [TamboUI 0.7](#tamboui-terminal-widget) | `TerminalElement` runs a local command. `TerminalWidget` displays a session you manage. | Experimental in `ghostty-tamboui` |
| [Swing](docs/swing.md) | Java2D renderer, Swing component and interactive PTY demo | POC in `ghostty-swing` |

### Rendering Shootout

[Render the same animation six ways](examples/src/main/examples/Shootout.java). This example runs directly in a terminal with Java 25+ and JBang. It doesn't need the Maven build.

```sh
jbang examples/src/main/examples/Shootout.java
```

<picture>
  <source media="(prefers-reduced-motion: reduce)" srcset="docs/shootout.png">
  <img src="docs/shootout.gif" alt="A divider sweeps across one rotating torus, comparing Braille cells with Kitty RGB graphics">
</picture>

On a terminal with Kitty graphics, press **k** then **v**. Drag the divider, move it with **h / l**, or press **a** to sweep automatically. Press **Space** to freeze the scene, **←** or **→** to change it, and **q** to quit. [Controls, image input and how to read the counters](docs/tamboui.md#rendering-shootout).

### Playground and Inspector

<picture>
  <source media="(prefers-reduced-motion: reduce)" srcset="docs/inspector.png">
  <img src="docs/inspector.gif" alt="Playground draws Braille waves while Inspector displays the live progress meter and OSC reports">
</picture>

[Playground](examples/src/main/examples/Playground.java) is a TamboUI app. [Inspector](examples/src/main/examples/Inspector.java) is a terminal that shows what the app sends. Run them together after the [local build](#try-it):

```sh
cd examples/src/main/examples
jbang Inspector.java jbang Playground.java
```

Press **p** to watch the app's progress reports drive the inspector's meter. Use **1–3** to switch tabs and **q** to quit. For the image tab on a Kitty graphics terminal, use `jbang Inspector.java --kitty jbang Playground.java`.

Run `jbang Inspector.java` alone to inspect your shell. Try `cd /tmp`, `false` and `vim`, or click a cell to see its colors and link target. [More demo commands](docs/tamboui.md#playground-and-inspector).

### One session, three views

![MultiView: the same shell keeps running while TamboUI, Swing and JavaFX detach and reattach](docs/multiview.svg)

[MultiView](examples/src/main/examples/MultiView.java) opens one shell in your terminal, a Swing window and a JavaFX window. Type in any view. Close both windows, detach the terminal view, then reattach: the same process, screen and scrollback are still there.

After the [local build](#try-it), run on a desktop with at least 80×25 cells in the host terminal:

```sh
cd examples/src/main/examples
jbang MultiView.java
# Or watch the same animation in all three views:
jbang MultiView.java --kitty jbang Shootout.java --kitty
```

In the host terminal, click the top bar or press **F1** (TamboUI), **F2** (Swing) or **F3** (JavaFX) to toggle each view. **Ctrl+]** ends the session. The grid stays at 80×24 so the views don't fight over the PTY size. Omit the first `--kitty` if your host doesn't support Kitty graphics.

### JavaFX output view

![JavaFX playback showing ANSI colors, Unicode and text styles](docs/terminal.png)

Run [the JavaFX example](examples/src/main/examples/Playback.java) after the same local build:

```sh
jbang examples/src/main/examples/FxTerminal.java      # Run an interactive shell
jbang examples/src/main/examples/Playback.java        # Open the sample above in a window
jbang examples/src/main/examples/Playback.java --png  # Write target/terminal.png without a display
```

Append a raw recording path to either command to see its final screen. This example doesn't start a shell.

On the FX thread, supply your own terminal and refresh after each batch of output:

```java
var view = new TerminalView(terminal);
terminal.write(bytes);
view.refresh();  // FX thread; uses dirty rows after the initial paint
view.finishOutput(); // at EOF, publish even an unterminated synchronized frame
view.close();    // when removing the view; the caller still owns terminal
```

See the [JavaFX guide](docs/javafx.md) for resizing, fonts, emoji, styling, input,
links, Kitty images and rendering a PNG without a display.

### Swing terminal view

After the [local build](#try-it), open a shell in a Swing window:

```sh
jbang examples/src/main/examples/SwingTerminal.java
```

See the [Swing guide](docs/swing.md) to embed the view in your own application.

### TamboUI terminal widget

`ghostty-tamboui` is an **experimental proof of concept**. Add a [TerminalElement](terminal/tamboui/README.md) to a Toolkit layout to run an interactive command, or use [TerminalWidget](docs/tamboui.md) with your own PTY or remote session.

After the [local build](#try-it), try the [split-pane demo](examples/src/main/examples/TamboTerminal.java). Each pane runs its own shell:

```sh
jbang examples/src/main/examples/TamboTerminal.java
```

Press **Ctrl+B**, then **v** to split right or **s** to split below.
Click a pane or use **Ctrl+B o** to switch, and **Ctrl+B z** to zoom or restore.
Ctrl+C goes to the focused program. Type `exit` or press **Ctrl+]** to close
a pane. Closing the last pane ends the demo.

In Kitty, Ghostty or Rex, try `kitten icat --transfer-mode=stream docs/terminal.png`
inside a pane. For another compatible terminal, start the demo with
[`--kitty`](docs/tamboui.md#kitty-graphics).

## Try it

### Gradle wrapper (preview)

With JDK 25, run these from the repository root (`gradlew.bat` on Windows):

```sh
./gradlew build smoke
./gradlew publishToMavenLocal
jbang examples/src/main/examples/Smoke.java
```

Gradle downloads a checksum-pinned [native release](docs/native-build.md#native-releases) for your machine. No Zig or GitHub credentials required. To compile from verified sources instead, run `./gradlew -PbuildNatives build smoke publishToMavenLocal`. This provisions Zig. On macOS install Xcode Command Line Tools first. There's no automatic fallback to compilation or runtime download.

On Windows ARM64, run `gradlew.bat build` without `smoke`. The build omits JavaFX and the examples because OpenJFX doesn't support that platform. For just the headless core use `./gradlew :ghostty-vt:build`. See [native builds](docs/native-build.md#gradle) for the offline cache, local mirrors and cross-compilation.

### Maven

On macOS or Linux, start with JDK 25+, Maven, Bash and curl.
The scripts install Zig locally and build the native library for your machine.

```sh
git clone https://github.com/maxandersen/ghostty-java.git
cd ghostty-java
scripts/install-zig.sh
scripts/pin-upstream.sh
scripts/build-native.sh
mvn install
```

The download script checks SHA-256 hashes and verifies signatures if `minisign` is installed.
Set `REQUIRE_SIGNATURE=1` to require signatures. See [native builds](docs/native-build.md) for other targets and existing Zig installations.

Without JBang, run the examples with Maven:

```sh
# Print the final screen as plain text, then with ANSI styles.
mvn -q -pl examples exec:exec -Dexample.mainClass=AnsiStream

# Open the JavaFX sample shown above.
mvn -pl examples exec:exec -Dexample.mainClass=Playback
```

For just the core, replace `mvn install` with `mvn -pl core/vt -am install`.
For a single frontend, use its directory instead, e.g. `mvn -pl terminal/swing -am install`.

In IntelliJ IDEA, open the root `pom.xml` as a Maven project or reload it if already open.
No profile is needed. To build without JavaFX (including on a Windows ARM64 JDK),
run `mvn -pl '!terminal/javafx,!examples' install`.

## Install

[Build locally](#try-it) or add the [Central Portal snapshots repository](docs/snapshots.md) to use the dependencies below. Snapshots aren't in the default Maven Central releases repository.
For a view, replace `ghostty-vt` with `ghostty-javafx`, `ghostty-tamboui` or `ghostty-swing` in the dependencies below.

```xml
<dependency>
  <groupId>dk.xam.ghostty</groupId><artifactId>ghostty-vt</artifactId><version>0.1.0-SNAPSHOT</version>
</dependency>
<dependency> <!-- native binary; use your platform's classifier -->
  <groupId>dk.xam.ghostty</groupId><artifactId>ghostty-vt-natives</artifactId>
  <version>1.0.1-1</version><classifier>osx-aarch64</classifier><scope>runtime</scope>
</dependency>
```

Gradle: `implementation("dk.xam.ghostty:ghostty-vt:0.1.0-SNAPSHOT")` and
`runtimeOnly("dk.xam.ghostty:ghostty-vt-natives:1.0.1-1:osx-aarch64")`.

Gradle users with a local Maven build need `mavenLocal()` in their repositories.

### How the native binary is chosen

`ghostty-vt-natives` packages prebuilt binaries. If you already have a compatible libghostty-vt, omit that dependency and [point the loader at your library](docs/compatibility.md#how-the-native-binary-is-chosen).

For prebuilt binaries, choose the classifier for your **JVM**, not necessarily your host CPU:

| Platform | Status |
|---|---|
| osx-aarch64, osx-x86_64 | ✔ full suite in CI + locally (macOS 13.0+) |
| linux-x86_64, linux-aarch64 | ✔ full suite in CI; smoke on Rocky Linux 8 (glibc ≥ 2.28) |
| windows-x86_64 | ✔ Windows 11 with an x64 JDK (tested under x64 emulation on Arm) |
| windows-aarch64 | ✔ Windows 11 on Arm with a native Arm64 JDK |

JavaFX 27 has no Windows ARM64 graphics artifact. For JavaFX on Windows on Arm,
use an x64 JDK and `windows-x86_64` natives.

Without a classifier, the JAR contains all platforms staged at build time:
normally just the host locally, or all six in the native Maven release.
The native version tracks the upstream library and our build number, independently
of Java snapshots. The FFM bindings still follow the Java version.

Pass the native-access flag to the JVM:

* Class path: `--enable-native-access=ALL-UNNAMED`
* Module path: `--enable-native-access=dk.xam.ghostty.vt.ffm,dk.xam.ghostty.vt` (add `,javafx.graphics` for JavaFX and `,dk.xam.ghostty.pty` for Unix PTY pixel sizes and foreground process lookup)

See [compatibility and native library loading](docs/compatibility.md) for version checks and library overrides.

## Headless rendering

Render loop without per-cell allocation:

```java
r.update();
r.forEachDirtyRow(row -> row.forEachCell(cell -> draw(row.index(), cell.column(),
        cell.codePoint(), cell.foregroundRgb(), cell.backgroundRgb(), cell.styleFlags())));
r.clean();   // next update reports only new damage (RenderDamage.None / Full / Rows[...])
```

See [how long rows and cells stay valid](docs/ownership.md) and [how to send terminal replies back to a PTY](docs/api-notes.md#terminal-replies-and-pty-input).

## Why another Java binding for Ghostty?

| Project | Why I built `ghostty-java` instead |
|---|---|
| [GhosttyFX](https://github.com/vlaaad/ghosttyfx) by [Vladislav Protsenko](https://github.com/vlaaad) | GhosttyFX is a great JavaFX terminal control. When I tried it, the core was tied to JavaFX and the view owned the backend session. I wanted to use libghostty-vt outside JavaFX and be able to dispose of a JavaFX view without killing the terminal. That's why I ended up writing my own bindings and view. |
| [JetBrains' IntelliJ terminal emulator](https://github.com/JetBrains/intellij-community/tree/master/plugins/terminal/emulator) | IntelliJ's [Ghostty implementation](https://github.com/JetBrains/intellij-community/tree/master/plugins/terminal/emulator/src/com/intellij/terminal/emulator/impl/ghostty) uses [handwritten Kotlin FFM bindings](https://github.com/JetBrains/intellij-community/blob/master/plugins/terminal/emulator/src/com/intellij/terminal/emulator/impl/ghostty/bindings/LibGhosttyVt.kt) for libghostty-vt. I wanted a standalone Java library I could use without Kotlin, Swing or the IntelliJ Platform. |

## Documentation

* [Architecture](docs/architecture.md) and [rendering options](docs/rendering.md)
* [Raw bindings](docs/api-notes.md#raw-bindings) and [raw FFM example](examples/src/main/examples/RawFfm.java)
* [Replay benchmark](benchmarks/README.md)

## Contributing

[Report bugs or request features](https://github.com/maxandersen/ghostty-java/issues).
For native loading problems, include your OS, JDK architecture and the loader error.

Follow [Try it](#try-it) to build and run the tests before submitting a pull request.
Regenerate bindings with `scripts/generate-bindings.sh` (jextract 25) and verify with `scripts/check-abi.sh`.
Maintainers: [publishing snapshots](docs/snapshots.md#publishing-snapshots).

## License

[MIT](LICENSE). See [NOTICE](NOTICE) for upstream attribution and third-party licensing details.

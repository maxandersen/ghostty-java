# Ghostty for Java

The default build includes the headless terminal and the [JavaFX output view](#javafx-output-view).
Applications that depend only on `ghostty-vt` do not pull in JavaFX.

## Headless terminal

Java 25 (FFM) bindings for [libghostty-vt](https://github.com/ghostty-org/ghostty/tree/vt-1.0.1/include/ghostty/vt),
Ghostty's terminal-emulation core: feed it bytes, get a screen.

* **Does:** VT parsing and terminal state (via libghostty-vt), a reusable render state with native
  dirty tracking, cell/style/color/cursor access, protocol replies, scrollback viewing, key/mouse/
  focus/paste encoding, Kitty graphics (images, placements, animation), and the **entire** C API as
  generated raw bindings.
* **Doesn't:** draw anything, spawn shells, manage PTYs, read keyboards, download binaries, or keep
  its own copy of the screen. No JavaFX/Swing/Kotlin/JLine/Pty4J dependencies.
* Independent project, not affiliated with Ghostty. Status: 0.1.0-SNAPSHOT. See
  [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md).

## Requirements

JDK 25+, and the native-access flag: `--enable-native-access=ALL-UNNAMED` (class path) or
`--enable-native-access=dk.xam.ghostty.vt.ffm,dk.xam.ghostty.vt`
(module path).

## Install

Not on Maven Central yet. [Build locally](#build-from-source) or use a
[GitHub Packages snapshot](#github-packages-snapshots) once published. Add:

```xml
<dependency>
  <groupId>dk.xam.ghostty</groupId><artifactId>ghostty-vt</artifactId><version>0.1.0-SNAPSHOT</version>
</dependency>
<dependency> <!-- native binary; use your platform's classifier -->
  <groupId>dk.xam.ghostty</groupId><artifactId>ghostty-vt-natives</artifactId>
  <version>0.1.0-SNAPSHOT</version><classifier>osx-aarch64</classifier><scope>runtime</scope>
</dependency>
```

Gradle: `implementation("dk.xam.ghostty:ghostty-vt:0.1.0-SNAPSHOT")` and
`runtimeOnly("dk.xam.ghostty:ghostty-vt-natives:0.1.0-SNAPSHOT:osx-aarch64")`.

### GitHub Packages snapshots

GitHub requires authentication even for public Maven packages. Add this repository
to your consuming project's POM, under `<repositories>`:

```xml
<repository>
  <id>ghostty-java-github</id>
  <url>https://maven.pkg.github.com/maxandersen/ghostty-java</url>
  <releases><enabled>false</enabled></releases>
  <snapshots><enabled>true</enabled></snapshots>
</repository>
```

Add a matching server under `<servers>` in `~/.m2/settings.xml`. Set
`GITHUB_USERNAME` and `GITHUB_PACKAGES_TOKEN` in your environment. Use a
[classic personal access token](https://docs.github.com/en/packages/working-with-a-github-packages-registry/working-with-the-apache-maven-registry)
with `read:packages` and access to the package. Keep credentials out of the POM.

```xml
<server>
  <id>ghostty-java-github</id>
  <username>${env.GITHUB_USERNAME}</username>
  <password>${env.GITHUB_PACKAGES_TOKEN}</password>
</server>
```

Use `mvn -U verify` to refresh snapshots. For JavaFX, replace `ghostty-vt` with
`ghostty-javafx`. Omit the native classifier to use the combined six-platform
JAR from CI instead of a single-platform JAR.

**Publishing:** In GitHub Actions, choose **ci → Run workflow** on `main` and
enable **Publish Maven snapshots to GitHub Packages**. Ordinary pushes and PRs
never publish. After the test matrix passes, Maven stages the parent, libraries
and six native builds in one deployment. JReleaser publishes only snapshots,
using the job's `GITHUB_TOKEN` with `packages: write`. No personal token, GitHub
release or Maven Central deployment is needed for publishing.

## Write bytes, read a row

```java
try (GhosttyTerminal t = GhosttyTerminal.create(80, 24);
     RenderState r = t.createRenderState()) {
    t.write("Hello \u001b[32mGhostty\u001b[0m!");   // bytes are canonical: t.write(byte[]) / MemorySegment
    r.update();
    System.out.println(r.row(0).text());            // Hello Ghostty!
    TerminalCell c = r.row(0).cell(6);              // owned snapshot: "G", Palette[2]
}
```

Render loop without per-cell allocation:

```java
r.update();
r.forEachDirtyRow(row -> row.forEachCell(cell -> draw(row.index(), cell.column(),
        cell.codePoint(), cell.foregroundRgb(), cell.backgroundRgb(), cell.styleFlags())));
r.clean();   // next update reports only new damage (RenderDamage.None / Full / Rows[...])
```

## Give terminal replies back to the PTY

```java
t.effects().onWritePty(bytes -> pty.getOutputStream().write(bytes)); // your transport
t.write(ptyOutputChunk);  // e.g. "ESC[6n" → onWritePty receives "ESC[row;colR" before write returns
byte[] keys = t.input().encodeKey(KeyEvent.press(GhosttyVt.GHOSTTY_KEY_C(), TerminalInput.CTRL, null, 'c'));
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

Full raw-only program: [`examples/raw-ffm`](examples/raw-ffm/src/main/java/examples/RawFfm.java).
Call `GhosttyLibrary.load()` first for readable load errors. Avoid `import static GhosttyVt.*`
next to the facade: its `GhosttyTerminal` layout field shadows the facade class.

## When borrowed things expire

| Thing | Valid until |
|---|---|
| `TerminalRow`, `CellView` | next `RenderState.update()`/`close()` (`CellView`: only inside `forEachCell`) → `StaleViewException` |
| pixels from `graphics().withPixels(id, seg -> …)` | the end of that callback (use `copyPixels` to keep) |
| native handle in `withNativeHandle` | the end of that callback |
| `TerminalCell`, `String`s, `Cursor`, `RenderColors`, `ImagePlacement`, `KittyImage` | forever (owned copies) |

Details: [docs/ownership.md](docs/ownership.md).

## How the native binary is chosen

1. `-Dghostty.vt.library=/path/to/libghostty-vt.{dylib,so}` or `-Dghostty.vt.library=C:\path\to\ghostty-vt.dll`
2. `-Dghostty.vt.useSystemLibrary=true` → `java.library.path`, then the OS loader
3. bundled `ghostty-vt-natives` jar for the detected classifier (SHA-256 checked, extracted to a
   temp dir or `-Dghostty.vt.extractDir`)

The version is checked before use (same major, ≥ 1.0.1); failures report path, expected/actual
version, OS/arch and the native-access flag. Never downloads anything.

| Platform | Status |
|---|---|
| osx-aarch64, osx-x86_64 | ✔ full suite in CI + locally (macOS 13.0+) |
| linux-x86_64, linux-aarch64 | ✔ full suite in CI; smoke on Rocky Linux 8 (glibc ≥ 2.28) |
| windows-x86_64 | ✔ Windows 11 with an x64 JDK (tested under x64 emulation on Arm) |
| windows-aarch64 | ✔ Windows 11 on Arm with a native Arm64 JDK |

See [docs/compatibility.md](docs/compatibility.md).

## JavaFX output view

Build or stage the host native library as described below, then from the repository root:

```sh
mvn install
mvn -pl examples/javafx-playback exec:exec
# Render the bundled sample without a display, or append a path to a raw ANSI byte stream.
mvn -pl examples/javafx-playback exec:exec -Dexample.args=--png
# Output: examples/javafx-playback/target/terminal.png
```

The example shows the final 80×24 screen, not a timed replay or an interactive shell.
A recording must contain only the output bytes; an asciinema JSON file is not a raw stream.
In a JavaFX app, supply your own terminal and refresh after each batch of output:

```java
var view = new TerminalView(terminal);
terminal.write(bytes);
view.refresh();  // FX thread; uses dirty rows after the initial paint
view.finishOutput(); // at EOF, publish even an unterminated synchronized frame
view.close();    // when removing the view; the caller still owns terminal
```

The view is a JavaFX `Region`. It prefers the current grid size and fits whole cells
into the space its parent gives it. Register a callback before layout to forward
the first size and subsequent grid or cell-size changes to a live backend:

```java
view.setOnTerminalResize(size -> backend.resize(
    size.columns(), size.rows(), size.widthPx(), size.heightPx()));
borderPane.setCenter(view);
```

The callback runs on the FX thread. Queue blocking work elsewhere. Pixel totals
cover only the grid in JavaFX logical pixels, excluding insets and partial cells.
Use `view.setAutoResize(false)` before layout for recordings or remote-controlled
grids. In that mode call `terminal.resize(...)` and `view.refresh()` yourself;
a smaller container clips the grid rather than reflowing it.

Use one active renderer per terminal. The host owns focus: request focus on the view for cursor and text blink.
Blinking text alternates between full and half opacity; already faint text
alternates between faint and hidden. An unfocused view in a scene shows a hollow cursor. `view.cursor()` exposes the last
presented position even when hidden; check for null before the first frame and
`inViewport()` when scrolled back.

Configure defaults with `terminal.setDefaultColors(fg, bg)`, `setDefaultCursorColor(rgb)`
and `setDefaultPalette(int[256])` (packed RGB). Applications can override these via OSC.
`setDefaultCursor(CursorStyle.BAR, true)` configures what a DECSCUSR reset restores.
Refresh after changing defaults. The view handles block, bar and underline cursors,
faint and inverse text, strike, overline and five underline styles with SGR 58 color.

### Fonts and emoji

The default is 15 pt. `TerminalFonts.defaults(size)` looks for installed JetBrains
Mono Nerd Font Mono or JetBrains Mono, then SF Mono, Menlo, Cascadia Mono,
Consolas, DejaVu Sans Mono, Liberation Mono and finally JavaFX Monospaced.
No fonts are installed or downloaded. Inspect `view.fonts()` for the actual faces.

To supply a regular face, use `new TerminalView(terminal, font)`. For full control,
pass a per-view resolver instead. It runs on the FX thread at construction and
when the size changes, not while painting:

```java
var view = new TerminalView(terminal, 15, size -> {
    var faces = TerminalFonts.of(Font.font("Monospaced", size));
    return new TerminalFonts(faces.regular(), faces.bold(),
            new Font("My Custom Italic", size), faces.boldItalic());
});
view.setFontSize(18); // calls the resolver again
```

Return `TerminalFonts.defaults(size)` to delegate discovery to the library, or
`TerminalFonts.of(font)` to resolve only the siblings of your own regular face.
Explicit `view.setFont(font)` replaces the resolver with that face and its siblings.
Only the regular face sets cell dimensions. Zoom refits the existing terminal on the next layout by default. Common single and double box rules, Unicode Block Elements and solid Powerline
separators are drawn on the grid, independent of the installed font.

Map specific code points to a different face without changing the grid. For
example, after loading a Nerd Font, map the BMP private-use range:

```java
var symbols = new Font("JetBrainsMono NFM Regular", view.fonts().regular().getSize());
view.setGlyphFontResolver((cp, face) -> cp >= 0xe000 && cp <= 0xf8ff ? symbols : null);
```

The callback receives the cluster's first code point and the selected styled
face. A non-null result overrides even vector symbols and emoji. Returning null
keeps normal rendering. Cache fonts outside the callback and update them on
zoom. This is explicit mapping, not automatic detection of missing glyphs.

#### Grid styling

Set standard JavaFX padding, borders and backgrounds directly on the view.
Padding and borders reduce the space available for cells. Use the `-gt-*`
properties for styling inside the grid:

```css
.terminal-view {
    -fx-padding: 8px 12px;
    -gt-cell-width-adjust: 1px;
    -gt-cell-height-adjust: 4px;
    -gt-baseline-offset: -1px;
    -gt-decoration-thickness: 2px;
    -gt-underline-offset: -1px;
    -gt-cursor-thickness: 3px;
    -gt-box-thickness: 1px;
}
```

Widths and heights are adjustments to the font measurement, rounded to whole
logical pixels. Positive offsets move down. Decoration thickness controls
underline, overline and strike. Cursor thickness applies to bars and underlines.
Box thickness defaults to automatic (0). Layout accounts for CSS changes before notifying the resize listener.

Grapheme widths and glyph rendering are independent. Before feeding output, use
`terminal.setDefaultMode(TerminalMode.GRAPHEME_CLUSTER, true)` to cluster joined
emoji by default. Applications can still switch DEC 2027 off.

JavaFX text is the default. For compound color emoji, explicitly initialize the
JDK font shaper once at startup (optionally on a worker), then share it:

```java
var emoji = EmojiRenderer.create(); // warm up before the first frame
// On the FX thread:
if (emoji.isSupported()) view.setEmojiRenderer(emoji);
```

The probe checks for a single color glyph for 👩‍💻, not just an installed font.
A negative result keeps JavaFX text even if the renderer is attached.
The renderer caches up to 128 sequences across its views. New sequences are
shaped synchronously on the FX thread. Unsupported or monochrome results use
JavaFX text. Pass null to detach; the cache can be collected once all references
are dropped. Color support depends on installed fonts and the JDK.

### Keyboard input

Keep one `TerminalKeys` per view. Route events **after** host shortcuts, only while the
terminal has focus. Queue the bytes for your transport rather than writing on the FX thread:

```java
var keys = new TerminalKeys(terminal.input());
view.setFocusTraversable(true);
view.focusedProperty().addListener((_, _, focused) -> {
    if (!focused) keys.reset();
});
view.addEventHandler(KeyEvent.ANY, event -> {
    var bytes = keys.encode(event);
    if (bytes != null && bytes.length != 0) {
        enqueueInput(bytes);
        event.consume();
    }
});
```

A printable press may return null while waiting for layout text. Don't consume that press.
The adapter pairs typed text with its key, tracks repeats and releases, and delegates
encoding to libghostty-vt using the current terminal modes. The static two-argument
helper only encodes isolated events; it can't track key lifetimes.

Option produces layout text by default on macOS. Use `new TerminalKeys(input, true)`
to treat it as terminal Alt. Ctrl+Alt on printable keys is reserved for AltGr text.
JavaFX doesn't distinguish left/right modifiers or supply portable hardware scan codes.

### Links on demand

```java
var links = view.links();
links.setOnHyperlink(this::confirmAndOpen); // OSC 8: label need not match target
links.addMatcher(TerminalLinks.URL, match -> confirmAndOpen(match.group()));
links.addMatcher(TerminalLinks.PATH, match -> previewFile(match.group()));
links.addMatcher(Pattern.compile("#([0-9]+)"), match -> previewIssue(match.group(1)));
```

On the FX thread call `links.hoverAt(column, row)` for a temporary underline,
or `links.at(column, row)` for just the hit. Both return null on a miss.
Call `clearHover()` on exit or modifier release. Only call `hit.activate()`
for an intentional click on the same hit, not a drag. A new frame clears the
underline and invalidates held hits. The host chooses modifiers, mouse
reporting precedence, trusted schemes, local/remote paths and confirmation.
No matcher runs during output or paint. Explicit OSC 8 labels win; otherwise
the first registered matching rule wins. Use trusted linear-time patterns;
Java regexes run synchronously. The built-ins are heuristics, not parsers.

One visible soft-wrapped line is cached, including misses. Detection skips
runs longer than seven rows or 4096 cells. Inference also skips partial
lines at viewport boundaries and lines over 8192 UTF-16 units. OSC 8 hit
ranges are local to the pointer for long labels; activation rechecks the
URI against the captured grid.

### Kitty images in JavaFX

For PNG uploads (`f=100`), call `KittyPng.install()` once at application startup,
before any other thread uses libghostty. The native decoder is process-wide.
It runs ImageIO on the terminal writer's thread, not a JavaFX task. The bridge
limits encoded data to 64 MiB. The ImageIO decoder rejects dimensions over
16,384 or more than 16,777,216 pixels before allocating the raster.
Headless hosts can supply their own `KittyGraphics.installPngDecoder(...)`;
the VT module has no ImageIO dependency.

Call `terminal.graphics().setStorageLimit(64L * 1024 * 1024)` before feeding image data.
Let layout establish cell geometry first or, for a fixed grid, call
`terminal.resize(columns, rows, cellWidthPx, cellHeightPx)` yourself.
Raw RGB/RGBA and zlib-compressed raw uploads work without a PNG decoder.
The view draws fixed above-text placements and Unicode placeholders
(`U=1`, U+10EEEE). libghostty resolves the placeholder IDs, diacritics and
visible row crops. Each view shares one upload across the image's placements
and keeps up to 128 visible images (16 MiB of decoded pixels total) for reuse
when only layout changes. This is separate from native storage and is not a
limit on GPU memory. Relative placements, general negative layers and animation
scheduling are not supported.

### Mouse input

Use `view.mouse()` on the FX thread. It uses the grid from the last `view.refresh()`.
Initialize it before forwarding application output. With a PTY writer registered,
CSI 16 t then reports JavaFX cell dimensions in the same logical pixels as SGR 1016
mouse coordinates. Without mouse geometry, size replies use the cell size from resize.
Install handlers on the view, not the scene, so the adapter can subtract the view’s insets.
Here the host reserves Shift for selection and scrolling history:

```java
var mouse = view.mouse();
view.focusedProperty().addListener((_, _, focused) -> {
    if (!focused) mouse.reset();
});
view.addEventHandler(MouseEvent.ANY, event -> {
    var bytes = mouse.encode(event, event.isShiftDown());
    if (bytes == null) {
        if (mouse.select(event)) {
            view.refresh();
            event.consume();
        }
        return;
    }
    if (bytes.length > 0) enqueueInput(bytes);
    event.consume();
});
view.addEventHandler(ScrollEvent.SCROLL, event -> {
    var bytes = mouse.encode(event, event.isShiftDown());
    if (bytes == null) return;
    if (bytes.length > 0) enqueueInput(bytes);
    else view.refresh();  // local viewport scroll; can also schedule the next frame
    event.consume();
});
```

The press determines who owns the drag and release. A tracked application gets
vertical wheel reports instead of local scrolling. Without tracking, wheel input
moves the native viewport. Call `mouse.select(event)` only for unhandled events
to opt into dragging, double-click word selection and triple-click line selection.
Holding a local drag above or below the grid scrolls history and extends the
selection until the pointer returns, the button is released or focus is reset.

### Selection and paste

The active screen owns the selection. Its anchor can scroll into history.
Use zero-based viewport coordinates for `selection.start(column, row, unit)`
and `selection.extendTo(column, row)`. A keyboard handler can call
`selection.adjust(Selection.Adjust.RIGHT)` and refresh when it returns true.

```java
var selection = terminal.selection();
String text = selection.text(); // empty if none; does not clear the highlight
if (!text.isEmpty()) copyToClipboard(text);
var bytes = terminal.input().encodePaste(clipboardText, this::confirmUnsafePaste);
if (bytes.length > 0) enqueueInput(bytes);
```

Clipboard access, shortcuts and confirmation UI belong to the host. For copy-on-select,
read the text on a handled mouse release. Ghostty joins soft wraps, preserves hard
line breaks and applies bracketed paste when requested. Declining an unsafe paste
sends nothing.

For JavaFX, configure a destination once per view. Plain text works without a
custom handler. A handler can choose among all advertised formats:

```java
view.setPasteTarget(this::enqueueInput, this::confirmUnsafePaste);
view.setPasteHandler((source, finish) -> {
    if (source.hasFiles()) uploadAndQuote(List.copyOf(source.getFiles()), finish);
    else if (source.hasImage()) saveScreenshot(source.getImage(), finish);
    else if (source.hasString()) finish.accept(source.getString());
});
view.pasteClipboard();          // menu or shortcut
view.paste(event.getDragboard()); // inside an accepted drop
view.pasteText("hello");        // already resolved; same safety and mode checks
```

Read clipboard or dragboard data on the FX thread during the callback, not after
a drop returns. Call `finish` once with the resulting text on any thread, or not
at all to cancel. Completion runs on the FX thread in completion order; closing
the view or replacing its paste target cancels pending deliveries. The host owns
drop acceptance, read-only checks, file lifetime, quoting and remote transfers.

See the [replay benchmark](benchmarks/README.md) for a local GhosttyFX comparison and
[renderer choices](docs/rendering.md) for the distinction between the VT and embedding APIs.
The [TamboUI backend idea](docs/tamboui.md) is deferred, not a dependency.

## Build from source

```sh
scripts/install-zig.sh                  # verified Zig 0.17.1 into .tools/ (or use any Zig 0.17.x via ZIG=...)
scripts/pin-upstream.sh                 # download + verify (sha256, minisign) libghostty-vt 1.0.1 release tarballs
scripts/build-native.sh                 # offline build → native-build/<classifier>/ (reproducible)
mvn install                             # installs artifacts for the examples
mvn -q -pl examples/ansi-stream exec:exec    # also: smoke, raw-ffm, render-damage, kitty-images
```

In IntelliJ IDEA, open the root `pom.xml` as a Maven project or reload it if already open.
No profile is needed. To build without JavaFX (including on a Windows ARM64 JDK),
run `mvn -pl '!ghostty-javafx,!examples/javafx-playback' install`.

Regenerate bindings: `scripts/generate-bindings.sh` (jextract 25), verify with `scripts/check-abi.sh`.
More: [docs/native-build.md](docs/native-build.md), [docs/architecture.md](docs/architecture.md),
[docs/api-notes.md](docs/api-notes.md) (what was verified in the C headers).

## How is this different from…

* **GhosttyFX**: a JavaFX terminal widget that manages a backend session. Here the headless model, JavaFX view and application-owned transport have independent lifetimes.
* **IntelliJ's terminal emulator**: a Kotlin/IntelliJ-platform emulator with its own model. This
  delegates all emulation to libghostty-vt and keeps no screen model of its own.

# Terminal emulation without a UI

Start with [`GhosttyTerminal`](vt/src/main/java/dk/xam/ghostty/vt/GhosttyTerminal.java) to feed a stream of bytes into a terminal and read its screen. The core doesn't launch a process or require a window.

- [`vt/`](vt/) — `ghostty-vt`, the Java API. See [write bytes, read a row](../README.md#write-bytes-read-a-row).
- [`ffm/`](ffm/) — `ghostty-vt-ffm`, the native loader and generated bindings. See [RawFfm.java](../examples/src/main/examples/RawFfm.java).
- [`natives/`](natives/) — `ghostty-vt-natives`, packaging for the platform libraries.

After [building the native library](../README.md#try-it), run from the repository root:

```sh
mvn -pl core/vt -am install
jbang examples/src/main/examples/Smoke.java
```

To display the screen in an application, see [terminal views](../terminal/).

# Compatibility

## Platforms (evidence, not aspiration)

| Classifier | Native build | Runtime tests | Evidence |
|---|---|---|---|
| osx-aarch64 | ✔ | ✔ full suite (72 tests) + all examples | Apple M4, macOS, JDK 25.0.2 |
| osx-x86_64 | ✔ (cross from arm64) | ✔ full suite (72 tests) + smoke | Temurin 25.0.5 x64 under Rosetta 2 |
| linux-x86_64 | ✔ cross-compiled, 209 symbols exported | ✘ not run | no Linux host/container available |
| linux-aarch64 | ✔ cross-compiled, 209 symbols exported | ✘ not run | " |
| windows-x86_64 | ✔ cross-compiled DLL | ✘ **unsupported** | generated layouts are LP64 (see below) |

Only verified platforms are staged into `ghostty-vt-natives` (classifier jars are created only for
staged platforms).

## Why Windows is excluded

jextract emits target-specific layouts. The committed bindings were generated on macOS (LP64:
`long` = 64-bit, `size_t` ↦ `C_LONG`). On Windows (LLP64) `C_LONG` is 32-bit, so every `size_t`
parameter/field would be mis-sized. Supporting Windows needs a second generation run on Windows
and a platform-selecting facade (or a multi-release style split). Linux/macOS 64-bit share LP64,
which is why one generation serves them — but Linux runtime is still unverified.

## Java

JDK 25+ (FFM is final; `MemorySegment.reinterpret`, upcalls and `Linker` downcalls are restricted
methods). Run with:

* module path: `--enable-native-access=io.github.maxandersen.ghosttyvt.ffm,io.github.maxandersen.ghosttyvt`
* class path: `--enable-native-access=ALL-UNNAMED`

Without the flag JDK 25 prints warnings; with `--illegal-native-access=deny` (used by our tests) it
fails. `GhosttyLibrary.nativeAccessEnabled()` and the load diagnostics report the state.

## Native version policy

* Bindings are generated from one pinned header set (`third_party/ghostty.properties`).
* At load, the library must have the same major version and be ≥ the header version (upstream rule
  in `version.h`). Newer minor versions are accepted; keys they add are simply unknown to us.
* Upgrading the pin: in `third_party/ghostty.properties` change the version, release base URL,
  tarball names, both SHA-256 values (take them from the release's signed `SHA256SUMS`) and the
  informational tag/commit; then run `scripts/pin-upstream.sh`, `scripts/build-native.sh`,
  `scripts/generate-bindings.sh`, review the generated diff, `mvn verify`.
* API compatibility of this library: 0.x — no stability promise yet. The raw module follows the C
  ABI one-to-one, so its compatibility is upstream's.

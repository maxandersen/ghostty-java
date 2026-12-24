# Compatibility

## Platforms (evidence, not aspiration)

| Classifier | Native build | Runtime tests | Requires | Evidence |
|---|---|---|---|---|
| osx-aarch64 | ✔ | ✔ 72 tests + examples | macOS 13.0+ | local Apple M4 (JDK 25.0.2) and GitHub `macos-15` |
| osx-x86_64 | ✔ | ✔ 72 tests + smoke | macOS 13.0+ | local Rosetta 2 (Temurin 25.0.5 x64) and GitHub `macos-15-intel` |
| linux-x86_64 | ✔ | ✔ 72 tests + smoke | glibc ≥ 2.28 (needs ≤ 2.27 symbols) | GitHub `ubuntu-24.04` + smoke in `rockylinux:8` container |
| linux-aarch64 | ✔ | ✔ 72 tests + smoke | glibc ≥ 2.28 | GitHub `ubuntu-24.04-arm` + smoke in `rockylinux:8` container |
| windows-x86_64 | ✔ cross-compiled DLL | ✔ 71 tests + classifier smoke | x64 JDK | Windows 11 Arm, emulated OpenJDK 25.0.2 x64; Unix fake-library test skipped |
| windows-aarch64 | ✔ cross-compiled DLL | ✔ 71 tests + classifier smoke | Arm64 JDK | Windows 11 Arm, native Microsoft OpenJDK 25.0.5.1; Unix fake-library test skipped |

CI run for the four Unix classifiers: https://github.com/maxandersen/ghostty-java/actions/runs/43278548345

Reproducibility: Linux binaries are byte-identical whether built natively on the CI runners or
cross-compiled on macOS (linux-x86_64 `4459d3cc…`, linux-aarch64 `073bc49a…`). macOS binaries
are reproducible on one machine but embed the build host's SDK version (26.2 locally vs 15.5 on
the runner: 53 bytes differ), so cross-machine identity needs the same macOS SDK.

Linux binaries always target `<arch>-linux-gnu.2.28` (`linux.glibc.min`), including native
builds: without it, a build on Ubuntu 24.04 linked against the runner's glibc and required
GLIBC_2.36 (would not load on RHEL 9 / Ubuntu 22.04). ELF exports are versioned
(`ghostty_*@@GHOSTTY_VT_1.0`).

## Sharing bindings across LP64 and LLP64

Windows on x64 and Arm64 has 32-bit C `long` but 64-bit pointers and `size_t`. The pinned API uses
`size_t`, `intptr_t`, `uintptr_t` and fixed-width integers, not plain C `long`.
The generator keeps jextract's raw `C_LONG` alias for compatibility but resolves it
through the running JVM's canonical `size_t` layout. Do not use this alias for an
unrelated Windows C `long`. A header introducing `long` stops regeneration for ABI review.

The JVM's native linker handles the calling convention. Tests compare all 68 structs and
unions (size, alignment, field offsets and sizes) with the loaded library's
`ghostty_type_json()` manifest. Each Windows job runs the core tests and loads its
classifier jar separately. Choose the DLL for the JVM, not the host CPU. On Windows 11
Arm the same combined jar selects `windows-aarch64` for the native JVM and
`windows-x86_64` for an emulated x64 JVM.

## Java

JDK 25+ (FFM is final; `MemorySegment.reinterpret`, upcalls and `Linker` downcalls are restricted
methods). Run with:

* module path: `--enable-native-access=dk.xam.ghostty.vt.ffm,dk.xam.ghostty.vt`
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

## How the native binary is chosen

1. `-Dghostty.vt.library=/path/to/libghostty-vt.{dylib,so}` or `-Dghostty.vt.library=C:\path\to\ghostty-vt.dll`
2. `-Dghostty.vt.useSystemLibrary=true` → `java.library.path`, then the OS loader
3. bundled `ghostty-vt-natives` jar for the detected classifier (SHA-256 checked, extracted to a
   temp dir or `-Dghostty.vt.extractDir`)

The version is checked before use (same major, ≥ 1.0.1); failures report path, expected/actual
version, OS/arch and the native-access flag. Never downloads anything.

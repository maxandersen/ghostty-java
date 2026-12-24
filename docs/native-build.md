# Building the native library

Toolchain: Zig **0.17.x** (`minimum_zig_version = 0.17.0` at the pin; 0.17.1 used), curl, bash,
optionally `minisign`. Nothing is downloaded at Java runtime, and with the default (tarball)
source mode nothing is downloaded during the native build either.

## Source: signed release tarballs

`third_party/ghostty.properties` pins the libghostty-vt **release tarballs** from
`release.files.ghostty.org` (upstream's supported packaging path, see their
`PACKAGING-LIBGHOSTTY.md`), by SHA-256:

* `libghostty-vt-<v>.tar.gz`: the library source (contains `LIB_VERSION`, so `zig build` builds
  the library without `-Demit-lib-vt`)
* `libghostty-vt-<v>-deps.tar.gz`: every Zig package the build needs, passed as `--system`

`scripts/pin-upstream.sh` downloads them once into `.ghostty-dist/downloads/` and then:

1. checks each file against the pinned SHA-256 (a mismatch deletes the file and fails),
2. checks the pinned hashes appear in the release's own `SHA256SUMS`,
3. verifies the minisign signatures of `SHA256SUMS` and both tarballs with upstream's release key
   (if `minisign` is installed; `REQUIRE_SIGNATURE=1` makes that mandatory, as CI does),
4. unpacks fresh copies and writes a verification marker; the build scripts refuse sources
   without it.

`scripts/build-native.sh` then builds **offline**: `--system <deps>` and a new, empty
`ZIG_GLOBAL_CACHE_DIR` (upstream requires an empty cache with Zig 0.17; it also proves nothing
else was used). Tested: the build succeeds with all HTTP(S) traffic pointed at a dead proxy.

Git fallback, for pinning an unreleased commit: `GHOSTTY_SOURCE_MODE=git scripts/pin-upstream.sh`
clones `ghostty.repo` at `ghostty.commit` into `.ghostty-src/`; the native build scripts honor the same
variable (git builds use `-Demit-lib-vt` and let Zig fetch dependencies). For `vt-1.0.1` both modes
produce byte-identical libraries.

### Refresh the bundled shell scripts

Run `scripts/update-shell-integration.sh` after changing the source pin. It uses
the same cached release source archive (downloading it if absent), verifies its
pinned SHA-256, then copies the Bash, Zsh and Fish files and Ghostty license to
`terminal/pty/src/main/resources/`. It doesn't need Zig or the dependency archive.
Review changes against upstream `src/termio/shell_integration.zig` and check the
license notices before committing. CI checks the local copy against the pin.

## Commands

```sh
scripts/install-zig.sh                     # optional: download Zig 0.17.1 into .tools/ (pinned sha256 + minisign)
scripts/pin-upstream.sh                    # fetch + verify release tarballs into .ghostty-dist/
scripts/build-native.sh                    # host build → native-build/<classifier>/
TARGET_CLASSIFIER=linux-x86_64 scripts/build-native.sh   # cross build (build-only evidence!)
scripts/generate-bindings.sh               # regenerate core/ffm/…/generated (needs jextract 25)
scripts/check-abi.sh                       # regen+diff, and declared ⊆ exported symbol check
mvn verify
```

* Build flags: `zig build --system <deps> -Doptimize=ReleaseFast -Dstrip=true -Dcpu=baseline`.
  `-Dcpu=baseline` keeps host-specific CPU features out of Linux builds (on macOS Ghostty's build
  already forces a generic CPU, so the flag doesn't change the macOS binary).
* `-Dstrip=true` makes builds **bit-reproducible**: without it the Mach-O debug map embeds absolute
  `.zig-cache` paths and archive mtimes (two clean builds differed in 281 bytes). With it, two clean
  osx-aarch64 builds produced the same SHA-256.
* Each staged binary gets `<lib>.sha256` (checked by the loader before `dlopen`) and
  `ghostty-vt-native.properties` (commit, tag, zig version, flags).
* jextract: `25+2-4` from <https://jdk.java.net/jextract/> (verify the published `.sha256`). Put it
  in `.tools/jextract-25` or set `JEXTRACT`.

## Windows x64 and Arm64

After verifying the tarballs on Linux or macOS, build for the target JVM:

```sh
TARGET_CLASSIFIER=windows-x86_64 scripts/build-native.sh   # x64 JDK
TARGET_CLASSIFIER=windows-aarch64 scripts/build-native.sh  # Arm64 JDK
```

Copy each staged `native-build/<classifier>/` directory (DLL, checksum and provenance)
to the same location in a Windows checkout. With JDK 25, run `mvn verify` on x64.
On a native ARM64 JDK, use PowerShell to run `mvn -pl '!terminal/javafx,!examples' verify`
because JavaFX 27 has no Windows ARM64 graphics artifact.
The natives module packages the combined jar and a classifier jar for each staged DLL.

Windows can keep an extracted DLL locked until the JVM exits, so temporary copies may
remain. Set `-Dghostty.vt.extractDir` to a private, persistent directory to reuse them.

## macOS notes

Zig ad-hoc ("linker-signed") signs the dylib. A binary extracted from a jar is not quarantined, so
Gatekeeper doesn't prompt; a dylib downloaded by a browser would need
`xattr -d com.apple.quarantine`. Notarized distribution is not set up.

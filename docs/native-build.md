# Building the native library

Toolchain: Zig **0.17.x** (`minimum_zig_version = 0.17.0` at the pin; 0.17.1 used), git, bash.
Nothing is downloaded at Java runtime. The Zig build fetches its pinned, hash-checked
dependencies at build time.

```sh
scripts/pin-upstream.sh                    # clone .ghostty-src at the pinned commit, verify tag + header version
scripts/build-native.sh                    # host build → native-build/<classifier>/
TARGET_CLASSIFIER=linux-x86_64 scripts/build-native.sh   # cross build (build-only evidence!)
scripts/generate-bindings.sh               # regenerate ghostty-vt-ffm/…/generated (needs jextract 25)
scripts/check-abi.sh                       # regen+diff, and declared ⊆ exported symbol check
mvn verify
```

* Build flags: `zig build -Demit-lib-vt -Doptimize=ReleaseFast -Dstrip=true`. `-Demit-lib-vt` is
  required in a git checkout (source tarballs carry a `LIB_VERSION` file instead).
* `-Dstrip=true` makes builds **bit-reproducible**: without it the Mach-O debug map embeds absolute
  `.zig-cache` paths and archive mtimes (two clean builds differed in 281 bytes). With it, two clean
  osx-aarch64 builds produced the same SHA-256.
* Each staged binary gets `<lib>.sha256` (checked by the loader before `dlopen`) and
  `ghostty-vt-native.properties` (commit, tag, zig version, flags).
* jextract: `25+2-4` from <https://jdk.java.net/jextract/> (verify the published `.sha256`). Put it
  in `.tools/jextract-25` or set `JEXTRACT`.

## macOS notes

Zig ad-hoc ("linker-signed") signs the dylib. A binary extracted from a jar is not quarantined, so
Gatekeeper doesn't prompt; a dylib downloaded by a browser would need
`xattr -d com.apple.quarantine`. Notarized distribution is not set up.

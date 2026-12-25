# Building the native library

## Gradle

The default build resolves only the host ZIP from the public GitHub Release named in [natives.properties](../third_party/natives.properties). No Zig, jextract or GitHub credentials are required. Gradle checks the archive SHA-256 before unpacking it. The Java loader separately checks the library's bundled checksum. A missing or corrupt ZIP stops the build.

To use a mirror, put the original ZIPs under `<root>/<release>/` and set `-PnativeRepository=/path/to/root` or use `.ghostty-dist/releases/` as the root. Mirrored ZIPs must match the same pinned hashes.

```sh
./gradlew build smoke                           # prebuilt host library
./gradlew --offline build                       # after warming the cache
./gradlew -PallNatives publishToMavenLocal       # combined JAR and six classifiers
./gradlew -PbuildNatives build smoke            # compile and use the host library
./gradlew buildNatives -PtargetClassifier=windows-x86_64
./gradlew buildNatives -PzigExecutable=/path/to/zig
./gradlew buildNatives -PghosttySource=../ghostty
```

`buildNatives` writes to `core/natives/build/from-source/<classifier>/`. Pass `-PbuildNatives` on **each** Gradle invocation that should consume that output. Don't run host tests against cross-built libraries. `-PghosttySource` is for development with a local checkout, which may fetch its own dependencies. It isn't the pinned offline release build.

[Komple](https://github.com/manriif/komple) installs the pinned Zig in `.komple/` and verifies the Zig signature. Gradle also checks the pinned SHA-256 before extraction. It verifies both Ghostty archives against [ghostty.properties](../third_party/ghostty.properties) and compiles with `--system` and private caches. On macOS the upstream build uses Apple command line tools. The Maven release workflow independently checks upstream Minisign signatures.

Maintainers on macOS and Linux can run `./gradlew checkAbi` (add `-PbuildNatives` to check a source build) or `./gradlew generateBindings` to update the committed Java sources. These tasks provision checksum-pinned jextract and invoke the existing Bash scripts. Normal builds use the checked-in bindings.

## Native releases

[These unofficial builds](https://github.com/maxandersen/ghostty-java/releases/tag/libghostty-vt-1.0.1-build.1) are independent of Java versions. Each `libghostty-vt-<version>-<classifier>.zip` contains the unmodified upstream C API headers in `include/`, a shared library and its checksum in `lib/`, build metadata, and license notices. No JNI or Java runtime is required. The Java JARs omit the headers.

For FFI, load the library by path. When linking a C executable against the library, configure the runtime library path and provide the major-version name expected by the dynamic loader. From the extracted directory:

```sh
ln -s libghostty-vt.so lib/libghostty-vt.so.1          # Linux
ln -s libghostty-vt.dylib lib/libghostty-vt.1.dylib    # macOS
```

For maintainers:

1. Check the upstream and Zig pins, [dependency manifest and license texts](../third_party/libghostty-vt/) before each upgrade. Compare with the verified source and dependency archives. Packaging rejects a changed upstream manifest.
2. Run **ci → Run workflow → Assemble and attest native release candidates** on the reviewed commit. Leave snapshot publishing off. The source jobs test on both architectures of macOS, Linux and Windows, including a Rocky Linux 8 smoke test. They produce one `native-release` artifact, not a public release.
3. Download that artifact from the successful run into a new directory. Check all six ZIPs against `SHA256SUMS` and verify their attestations against the expected source commit. For example, from the repository root:

```sh
gh run download "$RUN_ID" -n native-release -D native-release
(cd native-release && sha256sum -c SHA256SUMS)
for file in native-release/*; do
  gh attestation verify "$file" -R maxandersen/ghostty-java --source-digest "$COMMIT" \
    --signer-workflow maxandersen/ghostty-java/.github/workflows/ci.yml
done
```

4. Publish those files unchanged using a new GitHub release tagged `libghostty-vt-<version>-build.<n>` at the tested commit, with `--latest=false`. Never replace assets under an existing tag. Increment the build number for packaging or toolchain changes.
5. Update [natives.properties](../third_party/natives.properties) with the tag and the six archive hashes. Check a fresh `./gradlew -PallNatives build smoke` without a local mirror. Regular builds never resolve a floating release.

## Native Maven release

Until the first stable release, consumers use the [native snapshot](snapshots.md#publishing-snapshots). For a stable release, Gradle maps
`libghostty-vt-1.0.1-build.1` to `dk.xam.ghostty:ghostty-vt-natives:1.0.1-1`.
Changing Java code, including the FFM loader, does not require a native release.
Use a new build number if the Maven packaging changes.

1. Stage the verified binaries separately from Java snapshots, starting with an
   empty `build/staging-natives/`:

   ```sh
   ./gradlew -PnativeRelease :ghostty-vt-natives:publishAllPublicationsToNativeStagingRepository
   ```

2. Configure the [Central credentials](snapshots.md#publishing-snapshots) and
   Actions secrets `JRELEASER_GPG_PUBLIC_KEY`, `JRELEASER_GPG_SECRET_KEY`
   (ASCII-armored keys) and `JRELEASER_GPG_PASSPHRASE`. Publish the public key
   to a Central-supported keyserver first. Never commit signing material.
3. On `main`, run **ci → Run workflow** with only **Upload the pinned native
   Maven release** selected. After the platform and ABI checks, the job verifies
   the combined JAR and six classifiers. [JReleaser](../jreleaser-natives.yml)
   signs and uploads to [Central Portal](https://central.sonatype.com/publishing/deployments)
   for manual review. Check the version and files there before clicking **Publish**.
4. For the first release, or to stage a new pin before merging consumer changes,
   run the same upload locally from a reviewed checkout with signing configured:
   `JRELEASER_PROJECT_VERSION=1.0.1-1 jreleaser deploy --config-file=jreleaser-natives.yml`
   (use the staged version, JReleaser 1.27.0 and the same environment variables
   as the workflow). Add `--dry-run` to check the bundle without uploading.
   **Wait for the release to resolve from Maven Central before switching public
   consumers.** Keep the JBang directives, Maven POMs and README examples in sync
   with the pinned release. The Java libraries don't force a runtime dependency
   on bundled natives.

## Maven and shell scripts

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
* `-Dstrip=true` removes the Mach-O debug map with its local paths and archive timestamps. Builds with different SDKs can still have different hashes.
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

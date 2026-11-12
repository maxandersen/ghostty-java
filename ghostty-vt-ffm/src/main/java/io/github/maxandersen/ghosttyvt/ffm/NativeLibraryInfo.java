package io.github.maxandersen.ghosttyvt.ffm;

import java.nio.file.Path;

/**
 * Describes the libghostty-vt binary that was loaded and verified.
 *
 * @param path          file that was opened (or the bare library name for an OS search)
 * @param source        how it was found
 * @param platform      detected JVM platform
 * @param version       full library version string from {@code ghostty_version()}, e.g. {@code 1.0.1-dev+abc}
 * @param major         library major version ({@code GHOSTTY_BUILD_INFO_VERSION_MAJOR})
 * @param minor         library minor version
 * @param patch         library patch version
 * @param headerVersion version of the headers the bindings were generated from
 * @param nativeAccessEnabled whether the ffm module has native access enabled
 */
public record NativeLibraryInfo(
        Path path,
        Source source,
        GhosttyPlatform platform,
        String version,
        long major,
        long minor,
        long patch,
        String headerVersion,
        boolean nativeAccessEnabled) {

    /** Where the library came from, in resolution order. */
    public enum Source {
        /** {@code -Dghostty.vt.library=/path/to/lib}. */
        EXPLICIT_PATH,
        /** {@code -Dghostty.vt.useSystemLibrary=true}: {@code java.library.path} or OS loader search. */
        SYSTEM,
        /** Extracted from a {@code ghostty-vt-natives} jar on the class/module path. */
        BUNDLED
    }

    @Override
    public String toString() {
        return "libghostty-vt " + version + " (" + source + ": " + path + ", platform " + platform
                + ", headers " + headerVersion + ", native access " + (nativeAccessEnabled ? "enabled" : "NOT enabled") + ")";
    }
}

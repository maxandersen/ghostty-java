package io.github.maxandersen.ghosttyvt.ffm;

import java.util.Locale;

/**
 * Pure-Java OS/architecture detection. Never loads native code.
 *
 * <p>Classifiers match the {@code ghostty-vt-natives} artifact classifiers and the
 * {@code native-build/<classifier>} staging directories.
 */
public record GhosttyPlatform(String os, String arch) {

    /** The platform of the running JVM. */
    public static GhosttyPlatform current() {
        return of(System.getProperty("os.name", ""), System.getProperty("os.arch", ""));
    }

    /** Maps {@code os.name}/{@code os.arch} style values to a platform. */
    public static GhosttyPlatform of(String osName, String osArch) {
        String n = osName.toLowerCase(Locale.ROOT);
        String os;
        if (n.startsWith("mac") || n.startsWith("darwin")) os = "osx";
        else if (n.startsWith("linux")) os = "linux";
        else if (n.startsWith("windows")) os = "windows";
        else os = n.replaceAll("[^a-z0-9]", "");

        String a = osArch.toLowerCase(Locale.ROOT);
        String arch = switch (a) {
            case "aarch64", "arm64" -> "aarch64";
            case "x86_64", "amd64", "x64" -> "x86_64";
            default -> a.replaceAll("[^a-z0-9_]", "");
        };
        return new GhosttyPlatform(os, arch);
    }

    /** e.g. {@code osx-aarch64}. */
    public String classifier() {
        return os + "-" + arch;
    }

    /** Platform-specific file name of the shared library. */
    public String libraryFileName() {
        return switch (os) {
            case "osx" -> "libghostty-vt.dylib";
            case "windows" -> "ghostty-vt.dll";
            default -> "libghostty-vt.so";
        };
    }

    /**
     * Whether the generated bindings' layouts are valid here. They are generated on an LP64
     * target (64-bit macOS/Linux). Windows (LLP64) needs its own generation; see
     * docs/compatibility.md.
     */
    public boolean bindingsLayoutCompatible() {
        return ("osx".equals(os) || "linux".equals(os)) && ("aarch64".equals(arch) || "x86_64".equals(arch));
    }

    @Override
    public String toString() {
        return classifier();
    }
}

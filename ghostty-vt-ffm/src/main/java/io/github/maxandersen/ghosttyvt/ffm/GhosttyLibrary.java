package io.github.maxandersen.ghosttyvt.ffm;

import io.github.maxandersen.ghosttyvt.ffm.generated.GhosttyVtPin;

import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * Locates, loads and verifies libghostty-vt, and supplies the {@link SymbolLookup} used by the
 * generated bindings in {@code io.github.maxandersen.ghosttyvt.ffm.generated}.
 *
 * <h2>Resolution order</h2>
 * <ol>
 *   <li>{@value #LIBRARY_PATH_PROPERTY}: an explicit file path. If set, nothing else is tried.</li>
 *   <li>{@value #USE_SYSTEM_PROPERTY}{@code =true}: the platform file name in each
 *       {@code java.library.path} entry, then the OS loader search (e.g. {@code DYLD_LIBRARY_PATH},
 *       {@code LD_LIBRARY_PATH}). Off by default.</li>
 *   <li>A bundled binary from a {@code ghostty-vt-natives} jar
 *       ({@code ghostty-vt-natives/<classifier>/<file>}). It is extracted to
 *       {@value #EXTRACT_DIR_PROPERTY} (or a fresh temp directory) and its SHA-256 is checked against
 *       the {@code .sha256} file packaged next to it.</li>
 * </ol>
 * Nothing is ever downloaded.
 *
 * <h2>Verification</h2>
 * Before any generated binding can run, the library's version (via {@code ghostty_build_info})
 * must have the same major version as the headers and be at least as new, per the upstream
 * stability rules in {@code include/ghostty/vt/version.h}. Failures throw
 * {@link GhosttyNativeException} with path, expected/actual version, OS/arch and the native
 * access flag needed.
 *
 * <p>Raw-binding users should call {@link #load()} once up front: if it is skipped and loading
 * fails, the failure surfaces as an {@link ExceptionInInitializerError} from a generated class.
 *
 * <p>The library stays loaded for the life of the JVM (it is opened in the global arena).
 */
public final class GhosttyLibrary {

    /** System property: absolute path of the libghostty-vt shared library to load. */
    public static final String LIBRARY_PATH_PROPERTY = "ghostty.vt.library";
    /** System property: {@code true} to allow loading a system-installed libghostty-vt. */
    public static final String USE_SYSTEM_PROPERTY = "ghostty.vt.useSystemLibrary";
    /** System property: directory to extract bundled natives into (default: a new temp dir). */
    public static final String EXTRACT_DIR_PROPERTY = "ghostty.vt.extractDir";

    static final String RESOURCE_ROOT = "ghostty-vt-natives";
    private static final String MODULE_NAME = "io.github.maxandersen.ghosttyvt.ffm";

    // ghostty_build_info keys (include/ghostty/vt/build_info.h). Duplicated here only because the
    // check must run before the generated classes are initialized; a test asserts they match.
    static final int BUILD_INFO_VERSION_MAJOR = 6;
    static final int BUILD_INFO_VERSION_MINOR = 7;
    static final int BUILD_INFO_VERSION_PATCH = 8;

    private static SymbolLookup lookup;
    private static NativeLibraryInfo info;
    private static GhosttyNativeException failure;

    private GhosttyLibrary() {}

    /**
     * Loads and verifies the native library (idempotent, thread-safe).
     *
     * @return information about the loaded library
     * @throws GhosttyNativeException if it cannot be found, opened or is incompatible. The same
     *         failure is rethrown on later calls.
     */
    public static synchronized NativeLibraryInfo load() {
        if (info != null) return info;
        if (failure != null) throw new GhosttyNativeException(failure.getMessage(), failure);
        try {
            doLoad();
            return info;
        } catch (GhosttyNativeException e) {
            failure = e;
            throw e;
        } catch (RuntimeException | Error e) {
            failure = new GhosttyNativeException(diagnostics("Unexpected failure loading libghostty-vt", null, null), e);
            throw failure;
        }
    }

    /** Whether {@link #load()} has completed successfully. */
    public static synchronized boolean isLoaded() {
        return info != null;
    }

    /** Information about the loaded library, loading it if needed. */
    public static NativeLibraryInfo info() {
        return load();
    }

    /**
     * Symbol lookup for the loaded library. Used by the generated bindings; loads on first use.
     */
    public static synchronized SymbolLookup symbolLookup() {
        load();
        return lookup;
    }

    /** Whether the ffm module (or the unnamed module on the class path) may call native code without warnings. */
    public static boolean nativeAccessEnabled() {
        return GhosttyLibrary.class.getModule().isNativeAccessEnabled();
    }

    // ---------------------------------------------------------------------------------------

    private static void doLoad() {
        GhosttyPlatform platform = GhosttyPlatform.current();
        List<String> attempts = new ArrayList<>();

        String explicit = System.getProperty(LIBRARY_PATH_PROPERTY);
        if (explicit != null && !explicit.isBlank()) {
            Path p = Path.of(explicit).toAbsolutePath();
            if (!Files.isRegularFile(p)) {
                throw new GhosttyNativeException(diagnostics(
                        "-D" + LIBRARY_PATH_PROPERTY + " points to a missing file", p, null));
            }
            open(p, p.toString(), NativeLibraryInfo.Source.EXPLICIT_PATH, platform);
            return;
        }

        if (Boolean.getBoolean(USE_SYSTEM_PROPERTY)) {
            String file = platform.libraryFileName();
            for (String dir : System.getProperty("java.library.path", "").split(java.io.File.pathSeparator)) {
                if (dir.isBlank()) continue;
                Path p = Path.of(dir, file);
                attempts.add("java.library.path: " + p);
                if (Files.isRegularFile(p)) {
                    open(p, p.toString(), NativeLibraryInfo.Source.SYSTEM, platform);
                    return;
                }
            }
            attempts.add("OS loader search: " + file);
            try {
                open(Path.of(file), file, NativeLibraryInfo.Source.SYSTEM, platform);
                return;
            } catch (GhosttyNativeException e) {
                if (e.getCause() instanceof IllegalArgumentException) {
                    // not found by the OS loader; fall through to bundled
                } else {
                    throw e;
                }
            }
        }

        String resource = RESOURCE_ROOT + "/" + platform.classifier() + "/" + platform.libraryFileName();
        attempts.add("class path resource: " + resource);
        URL url = findResource(resource);
        if (url != null) {
            Path extracted = extract(url, resource, platform);
            open(extracted, extracted.toString(), NativeLibraryInfo.Source.BUNDLED, platform);
            return;
        }

        throw new GhosttyNativeException(diagnostics(
                "libghostty-vt not found. Tried:\n    " + String.join("\n    ", attempts)
                        + "\n  Fix: add the ghostty-vt-natives artifact for " + platform.classifier()
                        + ", or pass -D" + LIBRARY_PATH_PROPERTY + "=/path/to/" + platform.libraryFileName()
                        + ", or build one with scripts/build-native.sh",
                null, null));
    }

    private static URL findResource(String resource) {
        ClassLoader[] loaders = {GhosttyLibrary.class.getClassLoader(), Thread.currentThread().getContextClassLoader(),
                ClassLoader.getSystemClassLoader()};
        for (ClassLoader cl : loaders) {
            if (cl == null) continue;
            URL u = cl.getResource(resource);
            if (u != null) return u;
        }
        return null;
    }

    private static Path extract(URL url, String resource, GhosttyPlatform platform) {
        try {
            byte[] bytes;
            try (InputStream in = url.openStream()) {
                bytes = in.readAllBytes();
            }
            String expectedSha = readExpectedSha(resource);
            String actualSha = sha256(bytes);
            if (expectedSha == null) {
                throw new GhosttyNativeException(diagnostics(
                        "Bundled native " + url + " has no " + resource + ".sha256 checksum; refusing to load", null, null));
            }
            if (!expectedSha.equalsIgnoreCase(actualSha)) {
                throw new GhosttyNativeException(diagnostics(
                        "Bundled native " + url + " failed its checksum (expected " + expectedSha + ", got " + actualSha + ")",
                        null, null));
            }
            String dirProp = System.getProperty(EXTRACT_DIR_PROPERTY);
            Path dir;
            if (dirProp != null && !dirProp.isBlank()) {
                // Content-addressed subdirectory so different versions never overwrite each other.
                dir = Path.of(dirProp, actualSha.substring(0, 16));
                Files.createDirectories(dir);
            } else {
                dir = Files.createTempDirectory("ghostty-vt-");
                dir.toFile().deleteOnExit();
            }
            Path target = dir.resolve(platform.libraryFileName());
            if (!(Files.isRegularFile(target) && sha256(Files.readAllBytes(target)).equalsIgnoreCase(actualSha))) {
                Path tmp = Files.createTempFile(dir, "lib", ".tmp");
                Files.write(tmp, bytes);
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            }
            if (dirProp == null || dirProp.isBlank()) target.toFile().deleteOnExit();
            return target;
        } catch (IOException e) {
            throw new GhosttyNativeException(diagnostics("Could not extract bundled native " + url, null, null), e);
        }
    }

    private static String readExpectedSha(String resource) throws IOException {
        URL u = findResource(resource + ".sha256");
        if (u == null) return null;
        try (InputStream in = u.openStream()) {
            String s = new String(in.readAllBytes(), StandardCharsets.US_ASCII).trim();
            int sp = s.indexOf(' ');
            return sp > 0 ? s.substring(0, sp) : s;
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void open(Path path, String display, NativeLibraryInfo.Source source, GhosttyPlatform platform) {
        SymbolLookup l;
        try {
            l = path.isAbsolute() ? SymbolLookup.libraryLookup(path, Arena.global())
                    : SymbolLookup.libraryLookup(display, Arena.global());
        } catch (IllegalArgumentException e) {
            throw new GhosttyNativeException(diagnostics("Could not open native library", path, null), e);
        } catch (IllegalCallerException e) {
            throw new GhosttyNativeException(diagnostics("Native access denied while opening library", path, null), e);
        }

        long major, minor, patch;
        String version;
        try {
            Linker linker = Linker.nativeLinker();
            MethodHandle buildInfo = linker.downcallHandle(
                    l.find("ghostty_build_info").orElseThrow(() -> missing("ghostty_build_info", path)),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            MethodHandle versionFn = linker.downcallHandle(
                    l.find("ghostty_version").orElseThrow(() -> missing("ghostty_version", path)),
                    FunctionDescriptor.of(ValueLayout.ADDRESS));
            try (Arena a = Arena.ofConfined()) {
                MemorySegment out = a.allocate(ValueLayout.JAVA_LONG);
                major = buildInfoSize(buildInfo, BUILD_INFO_VERSION_MAJOR, out);
                minor = buildInfoSize(buildInfo, BUILD_INFO_VERSION_MINOR, out);
                patch = buildInfoSize(buildInfo, BUILD_INFO_VERSION_PATCH, out);
            }
            MemorySegment v = (MemorySegment) versionFn.invokeExact();
            version = v.equals(MemorySegment.NULL) ? "?" : v.reinterpret(256).getString(0);
        } catch (GhosttyNativeException e) {
            throw e;
        } catch (Throwable t) {
            throw new GhosttyNativeException(diagnostics("Could not query library version", path, null), t);
        }

        int hMaj = GhosttyVtPin.HEADER_VERSION_MAJOR, hMin = GhosttyVtPin.HEADER_VERSION_MINOR,
                hPat = GhosttyVtPin.HEADER_VERSION_PATCH;
        boolean compatible = major == hMaj && (minor > hMin || (minor == hMin && patch >= hPat));
        String actual = major + "." + minor + "." + patch + " (" + version + ")";
        if (!compatible) {
            throw new GhosttyNativeException(diagnostics(
                    "Incompatible libghostty-vt: bindings need " + hMaj + ".x >= " + GhosttyVtPin.HEADER_VERSION
                            + " (same major, at least as new as the headers)", path, actual));
        }
        lookup = l;
        info = new NativeLibraryInfo(path, source, platform, version, major, minor, patch,
                GhosttyVtPin.HEADER_VERSION, nativeAccessEnabled());
    }

    private static long buildInfoSize(MethodHandle buildInfo, int key, MemorySegment out) throws Throwable {
        out.set(ValueLayout.JAVA_LONG, 0, -1L);
        int r = (int) buildInfo.invokeExact(key, out);
        if (r != 0) throw new GhosttyNativeException("ghostty_build_info(" + key + ") returned " + r);
        return out.get(ValueLayout.JAVA_LONG, 0);
    }

    private static GhosttyNativeException missing(String symbol, Path path) {
        return new GhosttyNativeException(diagnostics("Symbol " + symbol + " not found; not a libghostty-vt library?", path, null));
    }

    static String diagnostics(String problem, Path path, String actualVersion) {
        GhosttyPlatform p = GhosttyPlatform.current();
        StringBuilder sb = new StringBuilder(problem);
        sb.append("\n  library path:     ").append(path == null ? "(none)" : path);
        sb.append("\n  expected version: ").append(GhosttyVtPin.HEADER_VERSION_MAJOR).append(".x >= ")
                .append(GhosttyVtPin.HEADER_VERSION).append(" (headers from ").append(GhosttyVtPin.UPSTREAM_TAG)
                .append(" @ ").append(GhosttyVtPin.UPSTREAM_COMMIT, 0, 12).append(')');
        sb.append("\n  actual version:   ").append(actualVersion == null ? "(unknown)" : actualVersion);
        sb.append("\n  os/arch:          ").append(System.getProperty("os.name")).append(' ')
                .append(System.getProperty("os.arch")).append(" -> ").append(p.classifier());
        if (!p.bindingsLayoutCompatible()) {
            sb.append(" (WARNING: generated layouts are LP64-only; this platform is unverified)");
        }
        sb.append("\n  java:             ").append(System.getProperty("java.version"));
        sb.append("\n  native access:    ").append(nativeAccessEnabled() ? "enabled" : "NOT enabled; run with --enable-native-access="
                + (GhosttyLibrary.class.getModule().isNamed() ? MODULE_NAME : "ALL-UNNAMED"));
        return sb.toString();
    }
}

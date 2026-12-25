package dk.xam.ghostty.vt.ffm;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Each scenario runs in a fresh JVM because the loader state is per process. */
class LoaderTest {

    record Result(int exit, String out) {}

    static Result probe(String... sysProps) throws Exception {
        String cp = String.join(File.pathSeparator,
                System.getProperty("jdk.module.path", ""), System.getProperty("java.class.path", ""));
        List<String> cmd = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "--enable-native-access=ALL-UNNAMED", "-cp", cp));
        cmd.addAll(List.of(sysProps));
        cmd.add(LoaderProbe.class.getName());
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return new Result(p.waitFor(), out);
    }

    static Path stagedLibrary() {
        GhosttyPlatform pl = GhosttyPlatform.current();
        Path p = Path.of(System.getProperty("ghostty.test.natives", "../../native-build"),
                pl.classifier(), pl.libraryFileName()).toAbsolutePath().normalize();
        if (System.getProperty("ghostty.test.natives") != null) {
            assertTrue(Files.isRegularFile(p), "no staged native at " + p);
        } else {
            Assumptions.assumeTrue(Files.isRegularFile(p), "no staged native at " + p);
        }
        return p;
    }

    @Test
    void bundledByDefault() throws Exception {
        Result r = probe();
        assertEquals(0, r.exit(), r.out());
        assertTrue(r.out().contains("LOADED BUNDLED"), r.out());
    }

    @Test
    void explicitPathWins() throws Exception {
        Result r = probe("-D" + GhosttyLibrary.LIBRARY_PATH_PROPERTY + "=" + stagedLibrary());
        assertEquals(0, r.exit(), r.out());
        assertTrue(r.out().contains("LOADED EXPLICIT_PATH"), r.out());
    }

    @Test
    void missingExplicitPathGivesDiagnostics(@TempDir Path dir) throws Exception {
        Path missing = dir.resolve(GhosttyPlatform.current().libraryFileName());
        Result r = probe("-D" + GhosttyLibrary.LIBRARY_PATH_PROPERTY + "=" + missing);
        assertEquals(3, r.exit(), r.out());
        assertTrue(r.out().contains("points to a missing file"), r.out());
        assertTrue(r.out().contains(missing.toString()), r.out());
        assertTrue(r.out().contains("expected version:"), r.out());
        assertTrue(r.out().contains("os/arch:"), r.out());
    }

    @Test
    void notALibraryIsRejected(@TempDir Path dir) throws Exception {
        Path junk = Files.writeString(dir.resolve("libghostty-vt.dylib"), "not a library");
        Result r = probe("-D" + GhosttyLibrary.LIBRARY_PATH_PROPERTY + "=" + junk);
        assertEquals(3, r.exit(), r.out());
        assertTrue(r.out().contains("Could not open native library"), r.out());
    }

    @Test
    void extractDirIsContentAddressed(@TempDir Path dir) throws Exception {
        Result r = probe("-D" + GhosttyLibrary.EXTRACT_DIR_PROPERTY + "=" + dir);
        assertEquals(0, r.exit(), r.out());
        try (var s = Files.walk(dir)) {
            assertTrue(s.anyMatch(p -> p.getFileName().toString().equals(GhosttyPlatform.current().libraryFileName())));
        }
        assertEquals(0, probe("-D" + GhosttyLibrary.EXTRACT_DIR_PROPERTY + "=" + dir).exit(), "reuses extraction");
    }

    /** Builds a fake libghostty-vt that reports version 2.0.0 and checks the loader refuses it. */
    @Test
    void abiMismatchFailsEarly(@TempDir Path dir) throws Exception {
        Path cc = Path.of("/usr/bin/cc");
        Assumptions.assumeTrue(Files.isExecutable(cc), "needs a C compiler");
        Path src = Files.writeString(dir.resolve("fake.c"), """
                #include <stddef.h>
                #include <string.h>
                int ghostty_build_info(int key, void* out) {
                  size_t v = key == 6 ? 2 : 0; memcpy(out, &v, sizeof v); return 0;
                }
                const char* ghostty_version(void) { return "2.0.0-fake"; }
                """);
        GhosttyPlatform pl = GhosttyPlatform.current();
        Path lib = dir.resolve(pl.libraryFileName());
        Process p = new ProcessBuilder(cc.toString(), "-shared", "-fPIC", "-o", lib.toString(), src.toString())
                .redirectErrorStream(true).start();
        String ccOut = new String(p.getInputStream().readAllBytes());
        Assumptions.assumeTrue(p.waitFor() == 0, "cc failed: " + ccOut);

        Result r = probe("-D" + GhosttyLibrary.LIBRARY_PATH_PROPERTY + "=" + lib);
        assertEquals(3, r.exit(), r.out());
        assertTrue(r.out().contains("Incompatible libghostty-vt"), r.out());
        assertTrue(r.out().contains("2.0.0 (2.0.0-fake)"), r.out());
        assertTrue(r.out().contains(lib.toString()), r.out());
    }

    @Test
    void platformMappingIsPureJava() {
        assertEquals("osx-aarch64", GhosttyPlatform.of("Mac OS X", "aarch64").classifier());
        assertEquals("linux-x86_64", GhosttyPlatform.of("Linux", "amd64").classifier());
        assertEquals("windows-x86_64", GhosttyPlatform.of("Windows 11", "amd64").classifier());
        assertEquals("ghostty-vt.dll", GhosttyPlatform.of("Windows 11", "amd64").libraryFileName());
        assertTrue(GhosttyPlatform.of("Windows 11", "amd64").bindingsLayoutCompatible());
        assertEquals("windows-aarch64", GhosttyPlatform.of("Windows 11", "arm64").classifier());
        assertTrue(GhosttyPlatform.of("Windows 11", "aarch64").bindingsLayoutCompatible());
        assertFalse(GhosttyPlatform.of("Windows 11", "x86").bindingsLayoutCompatible());
        assertTrue(GhosttyPlatform.of("Linux", "aarch64").bindingsLayoutCompatible());
    }

    @Test
    void inlineHelpersMatchHeaderSemantics() {
        short m = GhosttyInline.modeNew(2004, false);
        assertEquals(2004, GhosttyInline.modeValue(m));
        assertFalse(GhosttyInline.modeAnsi(m));
        assertTrue(GhosttyInline.modeAnsi(GhosttyInline.modeNew(4, true)));
        assertEquals(3, GhosttyInline.styleUnderline((short) (3 << 8 | 1)));
    }
}

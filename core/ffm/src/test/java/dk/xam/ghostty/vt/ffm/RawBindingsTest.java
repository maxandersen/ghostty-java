package dk.xam.ghostty.vt.ffm;

import com.google.gson.JsonParser;
import dk.xam.ghostty.vt.ffm.generated.GhosttyString;
import dk.xam.ghostty.vt.ffm.generated.GhosttyTerminalScrollViewport;
import dk.xam.ghostty.vt.ffm.generated.GhosttyVt;
import dk.xam.ghostty.vt.ffm.generated.GhosttyVtPin;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.GroupLayout;
import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;

import static dk.xam.ghostty.vt.ffm.generated.GhosttyVt.*;
import static java.lang.foreign.MemoryLayout.PathElement.groupElement;
import static java.lang.foreign.ValueLayout.*;
import static org.junit.jupiter.api.Assertions.*;

/** Direct calls through the generated bindings only — what a third party would write. */
class RawBindingsTest {

    @BeforeAll
    static void load() {
        NativeLibraryInfo info = GhosttyLibrary.load();
        System.out.println("Loaded " + info);
    }

    @Test
    void versionMatchesPinnedHeaders() {
        NativeLibraryInfo info = GhosttyLibrary.info();
        assertEquals(GhosttyVtPin.HEADER_VERSION_MAJOR, info.major());
        assertTrue(info.minor() >= GhosttyVtPin.HEADER_VERSION_MINOR);
        assertEquals(GHOSTTY_VT_VERSION_MAJOR(), GhosttyVtPin.HEADER_VERSION_MAJOR);
        assertEquals(GHOSTTY_VT_VERSION_MINOR(), GhosttyVtPin.HEADER_VERSION_MINOR);
        assertEquals(GHOSTTY_VT_VERSION_PATCH(), GhosttyVtPin.HEADER_VERSION_PATCH);
        String v = ghostty_version().getString(0);
        assertTrue(v.startsWith(info.major() + "."), v);
        assertTrue(info.nativeAccessEnabled(), "tests run with --enable-native-access");
    }

    @Test
    void loaderBuildInfoKeysMatchGeneratedConstants() {
        assertEquals(GHOSTTY_BUILD_INFO_VERSION_MAJOR(), GhosttyLibrary.BUILD_INFO_VERSION_MAJOR);
        assertEquals(GHOSTTY_BUILD_INFO_VERSION_MINOR(), GhosttyLibrary.BUILD_INFO_VERSION_MINOR);
        assertEquals(GHOSTTY_BUILD_INFO_VERSION_PATCH(), GhosttyLibrary.BUILD_INFO_VERSION_PATCH);
    }

    @Test
    void createWriteReadCursorAndTitle() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(C_POINTER);
            assertEquals(GHOSTTY_SUCCESS(), ghostty_terminal_new(MemorySegment.NULL, out, (short) 80, (short) 24));
            MemorySegment term = out.get(C_POINTER, 0);
            try {
                MemorySegment bytes = arena.allocateFrom("Hello\u001b]2;raw title\u0007", StandardCharsets.UTF_8);
                ghostty_terminal_vt_write(term, bytes, bytes.byteSize() - 1);

                MemorySegment u16 = arena.allocate(JAVA_SHORT);
                assertEquals(GHOSTTY_SUCCESS(), ghostty_terminal_get(term, GHOSTTY_TERMINAL_DATA_CURSOR_X(), u16));
                assertEquals(5, Short.toUnsignedInt(u16.get(JAVA_SHORT, 0)));
                assertEquals(GHOSTTY_SUCCESS(), ghostty_terminal_get(term, GHOSTTY_TERMINAL_DATA_COLS(), u16));
                assertEquals(80, Short.toUnsignedInt(u16.get(JAVA_SHORT, 0)));

                MemorySegment str = GhosttyString.allocate(arena);
                assertEquals(GHOSTTY_SUCCESS(), ghostty_terminal_get(term, GHOSTTY_TERMINAL_DATA_TITLE(), str));
                long len = GhosttyString.len(str);
                // GhosttyString is pointer + length, not NUL-terminated; borrowed until next mutation.
                assertEquals("raw title", new String(GhosttyString.ptr(str).reinterpret(len).toArray(JAVA_BYTE), StandardCharsets.UTF_8));
            } finally {
                ghostty_terminal_free(term);
            }
        }
    }

    @Test
    void byValueStructArgument() {
        // ghostty_terminal_scroll_viewport takes a tagged union struct by value.
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(C_POINTER);
            assertEquals(GHOSTTY_SUCCESS(), ghostty_terminal_new(MemorySegment.NULL, out, (short) 10, (short) 3));
            MemorySegment term = out.get(C_POINTER, 0);
            try {
                MemorySegment data = arena.allocateFrom("1\r\n2\r\n3\r\n4\r\n5\r\n6", StandardCharsets.US_ASCII);
                ghostty_terminal_vt_write(term, data, data.byteSize() - 1);
                MemorySegment sv = GhosttyTerminalScrollViewport.allocate(arena);
                GhosttyTerminalScrollViewport.tag(sv, GHOSTTY_TERMINAL_SCROLL_VIEWPORT_TOP());
                assertEquals(GHOSTTY_SUCCESS(), ghostty_terminal_scroll_viewport(term, sv));
                MemorySegment b = arena.allocate(C_BOOL);
                assertEquals(GHOSTTY_SUCCESS(), ghostty_terminal_get(term, GHOSTTY_TERMINAL_DATA_VIEWPORT_ACTIVE(), b));
                assertFalse(b.get(JAVA_BOOLEAN, 0), "viewport scrolled to top is not the active area");
            } finally {
                ghostty_terminal_free(term);
            }
        }
    }

    @Test
    void nativeErrorCodesAreReturnedNotThrown() {
        try (Arena arena = Arena.ofConfined()) {
            assertEquals(GHOSTTY_INVALID_VALUE(), ghostty_terminal_new(MemorySegment.NULL, MemorySegment.NULL, (short) 80, (short) 24));
            MemorySegment out = arena.allocate(C_POINTER);
            assertNotEquals(GHOSTTY_SUCCESS(), ghostty_terminal_new(MemorySegment.NULL, out, (short) 0, (short) 24));
        }
    }

    @Test
    void generatedLayoutsMatchNativeManifest() throws ReflectiveOperationException {
        var manifest = JsonParser.parseString(ghostty_type_json().getString(0)).getAsJsonObject();
        assertEquals(GhosttyVtPin.HEADER_VERSION, manifest.get("library_version").getAsString());
        assertEquals(C_LONG.byteSize(), manifest.getAsJsonObject("abi").get("usize_size").getAsLong());
        int checked = 0;
        for (var entry : manifest.getAsJsonObject("types").entrySet()) {
            var type = entry.getValue().getAsJsonObject();
            if (!type.has("fields")) continue;
            String name = entry.getKey();
            Class<?> binding = Class.forName(GhosttyVt.class.getPackageName() + "." + name);
            GroupLayout layout = (GroupLayout) binding.getMethod("layout").invoke(null);
            assertEquals(type.get("size").getAsLong(), layout.byteSize(), name);
            assertEquals(type.get("align").getAsLong(), layout.byteAlignment(), name);
            for (var field : type.getAsJsonObject("fields").entrySet()) {
                var member = groupElement(field.getKey());
                var nativeField = field.getValue().getAsJsonObject();
                String label = name + "." + field.getKey();
                assertEquals(nativeField.get("offset").getAsLong(), layout.byteOffset(member), label);
                assertEquals(nativeField.get("size").getAsLong(), layout.select(member).byteSize(), label);
            }
            checked++;
        }
        assertEquals(68, checked, "structs and unions in the pinned manifest");
    }
}

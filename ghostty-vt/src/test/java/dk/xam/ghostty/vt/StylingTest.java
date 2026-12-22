package dk.xam.ghostty.vt;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StylingTest {
    GhosttyTerminal t;
    RenderState rs;

    @BeforeEach
    void setUp() {
        t = GhosttyTerminal.create(40, 5);
        rs = t.createRenderState();
    }

    @AfterEach
    void tearDown() {
        t.close();
    }

    TerminalCell first(String sgr) {
        t.reset();
        t.write("\u001b[" + sgr + "mX");
        rs.update();
        return rs.row(0).cell(0);
    }

    @Test
    void themeDefaultsSurviveOscAndCursorResets() {
        assertThrows(IllegalArgumentException.class, () -> t.setDefaultPalette(new int[16]));
        int[] palette = new int[256];
        palette[1] = 0x123456;
        t.setDefaultPalette(palette);
        t.setDefaultCursor(CursorStyle.BAR, true);
        t.write("\033[41m \033]4;1;#abcdef\007\033[2 q");
        rs.update();
        assertEquals(0xabcdef, rs.row(0).cell(0).backgroundRgb());
        assertEquals(CursorStyle.BLOCK, rs.cursor().style());
        t.write("\033]104;1\007\033[0 q");
        rs.update();
        assertEquals(0x123456, rs.row(0).cell(0).backgroundRgb());
        assertEquals(CursorStyle.BAR, rs.cursor().style());
        assertTrue(rs.cursor().blinking());
    }

    @Test
    void ansi16() {
        assertEquals(new TerminalColor.Palette(1), first("31").style().foreground());
        assertEquals(new TerminalColor.Palette(9), first("91").style().foreground());
        assertEquals(new TerminalColor.Palette(4), first("44").style().background());
        assertEquals(new TerminalColor.Palette(12), first("104").style().background());
    }

    @Test
    void palette256ResolvesThroughPalette() {
        TerminalCell c = first("38;5;196");
        assertEquals(new TerminalColor.Palette(196), c.style().foreground());
        assertEquals(rs.colors().paletteColor(196), c.foregroundRgb());
        assertEquals(-1, c.backgroundRgb());
    }

    @Test
    void truecolor() {
        TerminalCell c = first("38;2;10;20;30;48;2;200;100;50");
        assertEquals(new TerminalColor.Rgb(10, 20, 30), c.style().foreground());
        assertEquals(new TerminalColor.Rgb(200, 100, 50), c.style().background());
        assertEquals(0x0A141E, c.foregroundRgb());
        assertEquals(0xC86432, c.backgroundRgb());
    }

    @Test
    void attributes() {
        CellStyle s = first("1;3;9;7;53").style();
        assertTrue(s.bold());
        assertTrue(s.italic());
        assertTrue(s.strikethrough());
        assertTrue(s.inverse());
        assertTrue(s.overline());
        assertFalse(s.faint());
        assertEquals(Underline.NONE, s.underline());
        assertTrue(first("2").style().faint());
        assertTrue(first("5").style().blink());
        assertTrue(first("8").style().invisible());
    }

    @Test
    void underlines() {
        assertEquals(Underline.SINGLE, first("4").style().underline());
        assertEquals(Underline.DOUBLE, first("21").style().underline());
        assertEquals(Underline.CURLY, first("4:3").style().underline());
        assertEquals(Underline.DOTTED, first("4:4").style().underline());
        assertEquals(Underline.DASHED, first("4:5").style().underline());
        CellStyle s = first("4:3;58;2;1;2;3").style();
        assertEquals(new TerminalColor.Rgb(1, 2, 3), s.underlineColor());
    }

    @Test
    void resetClearsStyle() {
        t.write("\u001b[1;31mA\u001b[0mB");
        rs.update();
        assertTrue(rs.row(0).cell(0).style().bold());
        assertTrue(rs.row(0).cell(1).style().isDefault());
    }

    @Test
    void cellViewPrimitiveAccessors() {
        t.write("\u001b[1;38;2;1;2;3mQ");
        rs.update();
        rs.row(0).forEachCell(c -> {
            if (c.column() != 0) return;
            assertEquals('Q', c.codePoint());
            assertEquals(1, c.graphemeLength());
            assertTrue(c.hasStyling());
            assertTrue((c.styleFlags() & CellStyle.BOLD) != 0);
            assertEquals(0x010203, c.foregroundRgb());
            assertEquals(CellWidth.NARROW, c.width());
        });
    }

    @Test
    void renderColors() {
        rs.update();
        RenderColors colors = rs.colors();
        assertEquals(256, colors.palette().length);
        assertEquals(0, colors.background(), "no defaults configured: render state reports black");

        t.setDefaultColors(0xEEEEEE, 0x101010);
        rs.update();
        assertEquals(0xEEEEEE, rs.colors().foreground());
        assertEquals(0x101010, rs.colors().background());
        rs.clean();

        t.write("\u001b]11;rgb:12/34/56\u001b\\"); // OSC 11 override on top of the default
        rs.update();
        assertEquals(0x123456, rs.colors().background());
        System.out.println("damage after OSC 11 background change: " + rs.damage());

        t.write("\u001b]4;1;rgb:01/02/03\u0007"); // palette change
        rs.update();
        assertEquals(0x010203, rs.colors().paletteColor(1));
        assertEquals(RenderDamage.FULL, rs.damage(), "palette change forces full redraw");
    }

    @Test
    void reverseVideoSwapsDefaults() {
        t.setDefaultColors(0xFFFFFF, 0x000000);
        t.write("\u001b[?5h");
        rs.update();
        assertEquals(0x000000, rs.colors().foreground());
        assertEquals(0xFFFFFF, rs.colors().background());
    }
}

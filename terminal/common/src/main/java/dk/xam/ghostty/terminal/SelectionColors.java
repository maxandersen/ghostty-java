package dk.xam.ghostty.terminal;

import dk.xam.ghostty.vt.RenderColors;

/** Per-view selected text and background as 0xRRGGBB. -1 uses the inverse terminal default. */
public record SelectionColors(int foreground, int background) {
    public static final SelectionColors INVERSE = new SelectionColors(-1, -1);

    public int foreground(RenderColors colors) { return foreground < 0 ? colors.background() : foreground; }
    public int background(RenderColors colors) { return background < 0 ? colors.foreground() : background; }

    public SelectionColors {
        if (foreground < -1 || foreground > 0xffffff || background < -1 || background > 0xffffff)
            throw new IllegalArgumentException("Expected RGB or -1");
    }
}

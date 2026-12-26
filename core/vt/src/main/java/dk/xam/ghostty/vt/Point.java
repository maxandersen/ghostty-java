package dk.xam.ghostty.vt;

import java.util.Objects;

/** A zero-based grid cell in the given coordinate system, not a pixel position. */
public record Point(PointTag tag, int column, long row) {
    public Point {
        Objects.requireNonNull(tag, "tag");
        if (column < 0 || column > 0xffff || row < 0 || row > 0xffff_ffffL)
            throw new IllegalArgumentException("point outside native coordinate range");
    }
}

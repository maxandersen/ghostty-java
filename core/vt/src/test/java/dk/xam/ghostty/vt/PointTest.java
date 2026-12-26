package dk.xam.ghostty.vt;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PointTest {

    @Test
    void pointsPreserveTheNativeUnsignedCoordinateRange() {
        var point = new Point(PointTag.SCREEN, 65535, 4294967295L);
        assertNotEquals(point, new Point(PointTag.HISTORY, point.column(), point.row()));
        assertThrows(NullPointerException.class, () -> new Point(null, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Point(PointTag.ACTIVE, -1, 0));
        assertThrows(IllegalArgumentException.class, () -> new Point(PointTag.VIEWPORT, 65536, 0));
        assertThrows(IllegalArgumentException.class, () -> new Point(PointTag.SCREEN, 0, -1));
        assertThrows(IllegalArgumentException.class, () -> new Point(PointTag.HISTORY, 0, 4294967296L));
    }
}

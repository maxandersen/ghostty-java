package dk.xam.ghostty.vt;

/** Coordinate systems for terminal grid cells, matching libghostty's GhosttyPointTag. */
public enum PointTag {
    /** The area the application can address, regardless of viewport position. */
    ACTIVE,
    /** The currently visible rows. */
    VIEWPORT,
    /** The full screen, starting at the oldest row including scrollback. */
    SCREEN,
    /** Scrollback only, excluding the active area. */
    HISTORY
}

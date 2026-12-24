package dk.xam.ghostty.javafx;

/** Compatibility entry point for the shared Kitty PNG decoder. */
public final class KittyPng {
    private KittyPng() {}

    /** Call at startup before other threads use libghostty, not when opening each view. */
    public static void install() {
        dk.xam.ghostty.terminal.KittyPng.install();
    }
}

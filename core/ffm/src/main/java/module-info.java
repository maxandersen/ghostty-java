/**
 * Raw FFM bindings for libghostty-vt.
 *
 * <p>{@code dk.xam.ghostty.vt.ffm.generated} is the jextract output for the whole
 * public C API at the pinned upstream revision. {@code dk.xam.ghostty.vt.ffm}
 * holds the hand-written native loader ({@link dk.xam.ghostty.vt.ffm.GhosttyLibrary}).
 *
 * <p>Run with {@code --enable-native-access=dk.xam.ghostty.vt.ffm} (module path)
 * or {@code --enable-native-access=ALL-UNNAMED} (class path).
 */
module dk.xam.ghostty.vt.ffm {
    exports dk.xam.ghostty.vt.ffm;
    exports dk.xam.ghostty.vt.ffm.generated;
}

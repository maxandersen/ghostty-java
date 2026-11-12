/**
 * Raw FFM bindings for libghostty-vt.
 *
 * <p>{@code io.github.maxandersen.ghosttyvt.ffm.generated} is the jextract output for the whole
 * public C API at the pinned upstream revision. {@code io.github.maxandersen.ghosttyvt.ffm}
 * holds the hand-written native loader ({@link io.github.maxandersen.ghosttyvt.ffm.GhosttyLibrary}).
 *
 * <p>Run with {@code --enable-native-access=io.github.maxandersen.ghosttyvt.ffm} (module path)
 * or {@code --enable-native-access=ALL-UNNAMED} (class path).
 */
module io.github.maxandersen.ghosttyvt.ffm {
    exports io.github.maxandersen.ghosttyvt.ffm;
    exports io.github.maxandersen.ghosttyvt.ffm.generated;
}

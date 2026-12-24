/**
 * Thin, ergonomic facade over libghostty-vt.
 *
 * <p>Requires native access: {@code --enable-native-access=dk.xam.ghostty.vt,dk.xam.ghostty.vt.ffm}
 * on the module path, or {@code --enable-native-access=ALL-UNNAMED} on the class path.
 * Raw bindings are re-exported (requires transitive) so nothing is hidden.
 */
module dk.xam.ghostty.vt {
    requires transitive dk.xam.ghostty.vt.ffm;
    exports dk.xam.ghostty.vt;
}

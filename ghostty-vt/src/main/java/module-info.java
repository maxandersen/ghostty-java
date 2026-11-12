/**
 * Thin, ergonomic facade over libghostty-vt.
 *
 * <p>Requires native access: {@code --enable-native-access=io.github.maxandersen.ghosttyvt,io.github.maxandersen.ghosttyvt.ffm}
 * on the module path, or {@code --enable-native-access=ALL-UNNAMED} on the class path.
 * Raw bindings are re-exported (requires transitive) so nothing is hidden.
 */
module io.github.maxandersen.ghosttyvt {
    requires transitive io.github.maxandersen.ghosttyvt.ffm;
    exports io.github.maxandersen.ghosttyvt;
}

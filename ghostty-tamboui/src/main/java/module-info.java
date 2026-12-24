module dk.xam.ghostty.tamboui {
    requires transitive dk.xam.ghostty.vt;
    requires transitive dev.tamboui.tui;
    requires static transitive dev.tamboui.toolkit;
    requires static pty4j;

    exports dk.xam.ghostty.tamboui;
}

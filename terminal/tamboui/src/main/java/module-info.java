module dk.xam.ghostty.tamboui {
    requires transitive dk.xam.ghostty.terminal;
    requires transitive dev.tamboui.tui;
    requires static transitive dev.tamboui.toolkit;
    requires static transitive dk.xam.ghostty.pty;

    exports dk.xam.ghostty.tamboui;
}

# Idea: a TamboUI backend backed by Ghostty

A possible optional `ghostty-tamboui` module would depend on `ghostty-vt` and
`tamboui-core`, not JavaFX. Extend TamboUI's `AbstractBackend` so its real
`AnsiCellWriter` translates diffs to ANSI. Buffer raw output until flush, feed it
to a caller-owned GhosttyTerminal, and expose its render state for assertions or
a JavaFX host. Provide bounded, bidirectional input for read/peek, encoded keys,
terminal replies and resize notifications. Don't block or reenter the terminal
inside synchronous native callbacks.

First experiment: render buffer A, apply the actual ANSI diff to B, and compare
the emulated visible cells with B (including wide glyphs, styles and cursor).
This complements TestBackend rather than replacing it. The same backend could
later host an unmodified TamboUI application in Valp without a subprocess.

The reverse direction is a different project: a TerminalWidget that maps an
emulated screen to a TamboUI buffer. Neither integration belongs in the VT core.

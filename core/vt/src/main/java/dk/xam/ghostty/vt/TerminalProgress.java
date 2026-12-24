package dk.xam.ghostty.vt;

import dk.xam.ghostty.vt.ffm.generated.GhosttyTerminalProgressReport;
import java.lang.foreign.MemorySegment;

/** Owned OSC 9;4 report. Progress is a percentage (0–100), or null when omitted. */
public record TerminalProgress(State state, Integer progress) {
    // Native enum order in terminal.h.
    public enum State { REMOVE, SET, ERROR, INDETERMINATE, PAUSE }

    static TerminalProgress copy(MemorySegment address) {
        var s = address.reinterpret(GhosttyTerminalProgressReport.sizeof());
        int progress = GhosttyTerminalProgressReport.progress(s);
        return new TerminalProgress(State.values()[GhosttyTerminalProgressReport.state(s)], progress < 0 ? null : progress);
    }
}

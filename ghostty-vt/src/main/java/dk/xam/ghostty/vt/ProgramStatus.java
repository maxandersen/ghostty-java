package dk.xam.ghostty.vt;

import dk.xam.ghostty.vt.ffm.generated.GhosttyTerminalProgramStatus;
import java.lang.foreign.MemorySegment;

/**
 * Owned OSC 7501 report. State and kind use the protocol's lowercase names.
 * Optional fields are null when absent. Title and message are decoded text.
 */
public record ProgramStatus(String id, String state, String kind, Integer progress,
                            String app, String title, String message) {
    // Native enum order in terminal.h.
    private static final String[] STATES = {"idle", "working", "done", "blocked", "error", "clear"};
    private static final String[] KINDS = {null, "permission", "question", "auth"};

    static ProgramStatus copy(MemorySegment address) {
        var s = address.reinterpret(GhosttyTerminalProgramStatus.sizeof());
        int progress = GhosttyTerminalProgramStatus.progress(s);
        return new ProgramStatus(text(GhosttyTerminalProgramStatus.id(s)),
                STATES[GhosttyTerminalProgramStatus.state(s)], KINDS[GhosttyTerminalProgramStatus.kind(s)],
                progress < 0 ? null : progress, text(GhosttyTerminalProgramStatus.app(s)),
                text(GhosttyTerminalProgramStatus.title(s)), text(GhosttyTerminalProgramStatus.message(s)));
    }

    private static String text(MemorySegment s) {
        var value = GhosttyTerminal.copyString(s);
        return value.isEmpty() ? null : value;
    }
}

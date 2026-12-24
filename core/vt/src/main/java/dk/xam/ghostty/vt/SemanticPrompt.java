package dk.xam.ghostty.vt;

import dk.xam.ghostty.vt.ffm.generated.GhosttyTerminalSemanticPrompt;
import java.lang.foreign.MemorySegment;

/**
 * Owned OSC 133 shell event. Shells may skip or repeat steps. Only PROMPT_START
 * has a prompt kind, OUTPUT_START may include a decoded command, and COMMAND_END
 * may include a signed exit code and error text. Missing fields are null.
 */
public record SemanticPrompt(Kind kind, PromptKind promptKind, Integer exitCode, String command, String error) {
    // Native enum order in terminal.h; zero is reserved for invalid events.
    public enum Kind { INVALID, PROMPT_START, INPUT_START, OUTPUT_START, COMMAND_END }
    public enum PromptKind { PRIMARY, RIGHT, CONTINUATION, SECONDARY }

    static SemanticPrompt copy(MemorySegment address) {
        var s = address.reinterpret(GhosttyTerminalSemanticPrompt.sizeof());
        var kind = Kind.values()[GhosttyTerminalSemanticPrompt.kind(s)];
        return new SemanticPrompt(kind,
                kind == Kind.PROMPT_START ? PromptKind.values()[GhosttyTerminalSemanticPrompt.prompt_kind(s)] : null,
                GhosttyTerminalSemanticPrompt.has_exit_code(s) ? GhosttyTerminalSemanticPrompt.exit_code(s) : null,
                text(GhosttyTerminalSemanticPrompt.command(s)), text(GhosttyTerminalSemanticPrompt.error(s)));
    }

    private static String text(MemorySegment s) {
        var value = GhosttyTerminal.copyString(s);
        return value.isEmpty() ? null : value;
    }
}

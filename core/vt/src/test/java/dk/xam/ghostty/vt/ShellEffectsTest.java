package dk.xam.ghostty.vt;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static dk.xam.ghostty.vt.SemanticPrompt.Kind.*;
import static dk.xam.ghostty.vt.TerminalProgress.State.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ShellEffectsTest {
    @Test
    void promptEventsOwnDecodedTextAndDistinguishMissingExitCode() {
        var events = new ArrayList<SemanticPrompt>();
        try (var t = GhosttyTerminal.create(80, 24)) {
            t.effects().onSemanticPrompt(events::add);
            t.write("\033]133;P;k=r\007\033]133;B\007\033]133;C;cmdline_url=ls%2");
            t.write("0-la\007\033]133;D;-1;err=boom\007\033]133;D;0\007\033]133;D\007");
            t.effects().onSemanticPrompt(null);
            t.write("\033]133;A\007");
        }
        assertEquals(List.of(
                new SemanticPrompt(PROMPT_START, SemanticPrompt.PromptKind.RIGHT, null, null, null),
                new SemanticPrompt(INPUT_START, null, null, null, null),
                new SemanticPrompt(OUTPUT_START, null, null, "ls -la", null),
                new SemanticPrompt(COMMAND_END, null, -1, null, "boom"),
                new SemanticPrompt(COMMAND_END, null, 0, null, null),
                new SemanticPrompt(COMMAND_END, null, null, null, null)), events);
    }

    @Test
    void progressRetainsLiteralStatesAndOptionalPercentages() {
        var reports = new ArrayList<TerminalProgress>();
        try (var t = GhosttyTerminal.create(80, 24)) {
            t.effects().onProgress(reports::add);
            t.write("\033]9;4;1;0\007\033]9;4;2;7\007\033]9;4;3\033\\\033]9;4;4;75\007\033]9;4;0;\007");
            t.effects().onProgress(null);
            t.write("\033]9;4;1;90\007");
        }
        assertEquals(List.of(new TerminalProgress(SET, 0), new TerminalProgress(ERROR, 7),
                new TerminalProgress(INDETERMINATE, null), new TerminalProgress(PAUSE, 75),
                new TerminalProgress(REMOVE, null)), reports);
    }
}

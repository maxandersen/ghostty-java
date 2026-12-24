package dk.xam.ghostty.terminal;

import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.ProgramStatus;
import dk.xam.ghostty.vt.SemanticPrompt;
import dk.xam.ghostty.vt.TerminalProgress;

import java.util.Objects;
import java.util.function.Consumer;

/** Latest shell-reported metadata. Reports are null until received; cwd is the raw OSC 7 value. */
public record TerminalStatus(String title, String cwd, ProgramStatus program, TerminalProgress progress,
                             SemanticPrompt prompt, String currentCommand, Integer lastExitCode) {
    /**
     * Install before feeding output. Publishes an initial snapshot and subsequent updates on the
     * writing thread. Takes the five corresponding effect slots, not the bell or PTY reply callbacks.
     * Dispatch UI work asynchronously; do not mutate the terminal in a callback.
     */
    public static void observe(GhosttyTerminal terminal, Consumer<TerminalStatus> listener) {
        Objects.requireNonNull(listener);
        class Reports {
            ProgramStatus program;
            TerminalProgress progress;
            SemanticPrompt prompt;
            String command;
            Integer lastExitCode;

            void shellEvent(SemanticPrompt event) {
                prompt = event;
                command = event.kind() == SemanticPrompt.Kind.OUTPUT_START ? event.command() : null;
                if (event.kind() == SemanticPrompt.Kind.COMMAND_END) lastExitCode = event.exitCode();
                publish();
            }

            void publish() {
                listener.accept(new TerminalStatus(terminal.title(), terminal.pwd(), program, progress,
                        prompt, command, lastExitCode));
            }
        }
        var reports = new Reports();
        terminal.effects().onTitleChanged(reports::publish).onPwdChanged(reports::publish)
                .onProgramStatus(value -> { reports.program = value; reports.publish(); })
                .onProgress(value -> { reports.progress = value; reports.publish(); })
                .onSemanticPrompt(reports::shellEvent);
        reports.publish();
    }
}

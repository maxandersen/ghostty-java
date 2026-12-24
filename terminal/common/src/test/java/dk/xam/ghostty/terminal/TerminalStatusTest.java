package dk.xam.ghostty.terminal;

import dk.xam.ghostty.vt.GhosttyTerminal;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class TerminalStatusTest {
    @Test void tracksShellReportsWithoutTreatingTheTitleAsACommand() {
        var updates = new ArrayList<TerminalStatus>();
        try (var terminal = GhosttyTerminal.create(80, 24)) {
            TerminalStatus.observe(terminal, updates::add);
            terminal.write("\033]2;editor\007\033]7;file://remote/tmp\007\033]133;C;cmdline_url=make%20test\007");
            terminal.write("\033]9;4;1;25\007\033]7501;id=job:state=working\007");
            var running = updates.getLast();
            assertEquals("editor", running.title());
            assertEquals("file://remote/tmp", running.cwd());
            assertEquals("make test", running.currentCommand());
            assertEquals(25, running.progress().progress());
            assertEquals("working", running.program().state());
            terminal.write("\033]133;D;12\007\033]133;A\007");
            assertEquals(12, updates.getLast().lastExitCode());
            assertNull(updates.getLast().currentCommand());
            assertNull(running.lastExitCode());
        }
    }
}

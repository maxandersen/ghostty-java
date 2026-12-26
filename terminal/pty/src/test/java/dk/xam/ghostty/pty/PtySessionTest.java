package dk.xam.ghostty.pty;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs({OS.LINUX, OS.MAC})
@Timeout(15)
class PtySessionTest {
    @Test void enclosingTerminalNeedsBothGridAndPixelDimensions() {
        assertTrue(UnixPty.measuredSize(80, 24, 0, 0).isEmpty());
        assertTrue(UnixPty.measuredSize(0, 24, 800, 480).isEmpty());
        assertTrue(UnixPty.measuredSize(80, 24, 800, 0).isEmpty());
        assertEquals(new dk.xam.ghostty.terminal.TerminalSize(80, 24, 10, 20),
                UnixPty.measuredSize(80, 24, 801, 479).orElseThrow());
    }

    @Test void terminalRepliesReachTheCommandWithoutAView() throws Exception {
        try (var session = new PtySession(32, 4)) {
            session.start(Map.of(), "/bin/sh", "-c",
                    "stty raw -echo; printf '\\033[2;5H\\033[6n'; " +
                    "reply=$(dd bs=1 count=6 2>/dev/null); printf '\\033]2;%s\\007' \"${reply#??}\"");
            session.completion().toCompletableFuture().get(5, TimeUnit.SECONDS);
            assertEquals("2;5R", session.status().title());
        }
    }

    @Test void closeStopsAnActiveSession() throws Exception {
        var ready = new CountDownLatch(1);
        var session = new PtySession(32, 4);
        try (session) {
            session.onOutput(ready::countDown);
            session.start(Map.of(), "/bin/sh", "-c", "echo ready; read input");
            assertTrue(ready.await(5, TimeUnit.SECONDS));
        }
        assertTrue(session.isFinished());
        assertTrue(session.terminal().isClosed());
        assertFalse(session.offer(new byte[]{1}));
    }

    @Test void commandSurvivesDetachingAViewAndFinishesAfterFinalOutput() throws Exception {
        var ready = new CountDownLatch(1);
        var session = new PtySession(32, 4);
        var terminal = session.terminal();
        try (session) {
            session.onStatusChanged(status -> { if (!status.title().isEmpty()) ready.countDown(); });
            try (var first = terminal.createRenderState()) {
                session.start(Map.of("NAME", "world"), "/bin/sh", "-c",
                        "printf '\\033]2;%s\\007' $$; read answer; echo $NAME:$answer; stty size");
                assertTrue(ready.await(5, TimeUnit.SECONDS));
                first.update();
            }
            assertFalse(session.isFinished());
            assertEquals(Long.parseLong(session.status().title()), session.foregroundProcess().orElseThrow().pid());
            session.resize(40, 8);
            session.send("yes\r".getBytes(StandardCharsets.UTF_8));
            session.completion().toCompletableFuture().get(5, TimeUnit.SECONDS);
            try (var next = terminal.createRenderState()) {
                next.update();
                assertTrue(next.row(1).text().contains("world:yes"));
                assertTrue(next.row(2).text().contains("8 40"));
            }
        }
        assertTrue(terminal.isClosed());
    }
}

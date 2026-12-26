package examples;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Modifier;
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.element.ElementRegistry;
import dev.tamboui.toolkit.element.RenderContext;
import dev.tamboui.toolkit.event.EventResult;
import dev.tamboui.toolkit.event.EventRouter;
import dev.tamboui.toolkit.focus.FocusManager;
import dev.tamboui.tui.event.MouseButton;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dk.xam.ghostty.tamboui.TerminalElement;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TerminalElementTest {
    @Test @Timeout(10) @EnabledOnOs({OS.MAC, OS.LINUX})
    void childReceivesHostPixelsAtStartupAfterScalingAndAfterLayout() throws Exception {
        var buffer = Buffer.empty(Rect.of(50, 10));
        var frame = Frame.forTesting(buffer);
        var context = RenderContext.empty();
        String query = "printf '\\033[16t'; reply=$(dd bs=1 count=10 2>/dev/null); echo \"cell:${reply#??}\"";
        try (var child = new TerminalElement(Map.of(), "/bin/sh", "-c",
                "stty raw -echo; for n in 1 2 3; do printf '%s:' $n; " + query
                        + "; dd bs=1 count=1 >/dev/null 2>&1; done")
                .cellPixels(10, 20)) {
            var area = Rect.of(40, 8);
            for (int i = 0; i < 3; i++) {
                if (i == 1) child.cellPixels(18, 36);
                if (i == 2) area = buffer.area();
                child.render(frame, area, context);
                if (i > 0) child.handleKeyEvent(KeyEvent.ofKey(KeyCode.ENTER), true);
                String expected = (i + 1) + (i == 0 ? ":cell:6;20;10t" : ":cell:6;36;18t");
                while (!buffer.toAnsiString().contains(expected)) {
                    child.render(frame, area, context);
                    Thread.sleep(10);
                }
            }
        }
    }

    @Test @Timeout(10) @EnabledOnOs({OS.MAC, OS.LINUX})
    void embeddedCommandKeepsItsEnvironmentAndResizesWithoutRestarting() throws Exception {
        var buffer = Buffer.empty(Rect.of(50, 10));
        var frame = Frame.forTesting(buffer);
        var context = RenderContext.empty();
        var exits = new java.util.concurrent.atomic.AtomicInteger();
        try (var child = new TerminalElement(Map.of("GREETING", "hello world"), "/bin/sh", "-c",
                "echo ready; read answer; echo \"$GREETING:$answer\"; stty size").onExit(exits::incrementAndGet)) {
            var area = Rect.of(40, 8);
            while (!buffer.toAnsiString().contains("ready")) {
                child.render(frame, area, context);
                assertEquals(0, exits.get());
                Thread.sleep(10);
            }
            child.render(frame, buffer.area(), context);
            var router = new EventRouter(new FocusManager(), new ElementRegistry());
            router.registerElement(child, buffer.area());
            router.route(MouseEvent.press(MouseButton.LEFT, 0, 0));
            router.route(MouseEvent.drag(MouseButton.LEFT, 3, 0));
            router.route(MouseEvent.release(MouseButton.LEFT, 3, 0));
            child.render(frame, buffer.area(), context);
            assertTrue(buffer.get(3, 0).style().effectiveModifiers().contains(Modifier.REVERSED));
            assertFalse(buffer.get(4, 0).style().effectiveModifiers().contains(Modifier.REVERSED));

            assertEquals(EventResult.UNHANDLED, child.handleKeyEvent(KeyEvent.ofChar('x'), false));
            assertEquals(EventResult.HANDLED, child.handleKeyEvent(KeyEvent.ofChar('y'), true));
            assertEquals(EventResult.HANDLED, child.handleKeyEvent(KeyEvent.ofKey(KeyCode.ENTER), true));
            while (exits.get() == 0) {
                child.render(frame, buffer.area(), context);
                Thread.sleep(10);
            }
            child.render(frame, buffer.area(), context);
            assertEquals(1, exits.get());
            assertTrue(buffer.toAnsiString().contains("hello world:y"));
            assertTrue(buffer.toAnsiString().contains("10 50"));
        }
    }
}

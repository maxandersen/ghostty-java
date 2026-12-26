package dk.xam.ghostty.vt;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class EffectsTest {

    @Test
    void nativeProgramStatusPreservesOrderAndOwnsReportText() {
        var reports = new java.util.ArrayList<ProgramStatus>();
        var replies = new ByteArrayOutputStream();
        try (var t = GhosttyTerminal.create(80, 24)) {
            t.effects().onWritePty(replies::writeBytes).onProgramStatus(reports::add);
            t.write("\033[6n\033]750");
            t.write("1;?\007\033[c\033]7501;id=job:state=blocked:kind=permission:progress=42:app=pi:title=SGk=:msg=QXBwbHk/\033");
            t.write("\\\033]7501;state=done\007");
            var reply = replies.toString(StandardCharsets.US_ASCII);
            assertTrue(reply.startsWith("\033[1;1R\033]7501;?"), reply);
            assertEquals(reply.indexOf("7501;"), reply.lastIndexOf("7501;"));
            assertTrue(reply.contains("\007\033[?"), reply);
            replies.reset();
            t.effects().onProgramStatus(null);
            t.write("\033]7501;?\007\033]7501;state=idle\007");
            assertEquals(0, replies.size());
        }
        assertEquals(java.util.List.of(
                new ProgramStatus("job", "blocked", "permission", 42, "pi", "Hi", "Apply?"),
                new ProgramStatus(null, "done", null, null, null, null, null)), reports);
    }

    @Test
    void queryRepliesReachPtyWriter() {
        try (GhosttyTerminal t = GhosttyTerminal.create(80, 24)) {
            ByteArrayOutputStream pty = new ByteArrayOutputStream();
            t.effects().onWritePty(pty::writeBytes);
            t.write("\u001b[?7$p"); // DECRQM wraparound
            assertEquals("\u001b[?7;1$y", pty.toString(StandardCharsets.US_ASCII));
            pty.reset();
            t.write("\u001b[5;10H\u001b[6n"); // DSR cursor position
            assertEquals("\u001b[5;10R", pty.toString(StandardCharsets.US_ASCII));
            pty.reset();
            t.write("\u001b[c"); // primary DA
            assertTrue(pty.toString(StandardCharsets.US_ASCII).startsWith("\u001b[?"), pty.toString());
        }
    }

    @Test
    void repliesSplitAcrossWrites() {
        try (GhosttyTerminal t = GhosttyTerminal.create(80, 24)) {
            ByteArrayOutputStream pty = new ByteArrayOutputStream();
            t.effects().onWritePty(pty::writeBytes);
            t.write("\u001b[");
            assertEquals(0, pty.size());
            t.write("6n");
            assertEquals("\u001b[1;1R", pty.toString(StandardCharsets.US_ASCII));
        }
    }

    @Test
    void sizeQueriesFollowResizeBeforeTheNextMouseEvent() {
        try (var t = GhosttyTerminal.create(80, 24)) {
            var pty = new ByteArrayOutputStream();
            t.effects().onWritePty(pty::writeBytes);
            t.input().setMouseGeometry(720, 432, 9, 18);
            t.resize(80, 24, 18, 36); // Scale changed before the next mouse event.
            t.write("\033[16t\033[14t");
            t.resize(90, 30);
            t.write("\033[18t\033[14t");
            assertEquals("\033[6;36;18t\033[4;864;1440t\033[8;30;90t\033[4;1080;1620t",
                    pty.toString(StandardCharsets.US_ASCII));
        }
    }

    @Test
    void noWriterMeansNoReply() {
        try (GhosttyTerminal t = GhosttyTerminal.create(80, 24)) {
            ByteArrayOutputStream pty = new ByteArrayOutputStream();
            t.effects().onWritePty(pty::writeBytes);
            t.effects().onWritePty(null);
            t.write("\u001b[6n");
            assertEquals(0, pty.size());
        }
    }

    @Test
    void bellTitlePwd() {
        try (GhosttyTerminal t = GhosttyTerminal.create(80, 24)) {
            AtomicInteger bells = new AtomicInteger();
            String[] title = new String[1];
            AtomicInteger pwd = new AtomicInteger();
            t.effects().onBell(bells::incrementAndGet)
                    .onTitleChanged(() -> title[0] = t.title()) // reading state from a callback is allowed
                    .onPwdChanged(pwd::incrementAndGet);
            t.write("\u0007a\u0007");
            t.write("\u001b]2;Hello Effects\u001b\\");
            t.write("\u001b]7;file://h/x\u0007");
            assertEquals(2, bells.get());
            assertEquals("Hello Effects", title[0]);
            assertEquals(1, pwd.get());
        }
    }

    @Test
    void callbackExceptionsDoNotEscapeIntoNative() {
        try (GhosttyTerminal t = GhosttyTerminal.create(80, 24); RenderState rs = t.createRenderState()) {
            t.effects().onWritePty(b -> { throw new IllegalStateException("boom"); });
            GhosttyCallbackException e = assertThrows(GhosttyCallbackException.class, () -> t.write("\u001b[6n\u001b[6nafter"));
            assertEquals("boom", e.getCause().getMessage());
            assertEquals(1, e.getSuppressed().length, "second failure attached as suppressed");
            rs.update();
            assertEquals("after", rs.row(0).text(), "rest of the write was processed");
            t.effects().onWritePty(b -> {});
            t.write("\u001b[6n"); // terminal still healthy
        }
    }

    @Test
    void reentrantWriteFromCallbackIsRejected() {
        try (GhosttyTerminal t = GhosttyTerminal.create(80, 24)) {
            t.effects().onBell(() -> t.write("nope"));
            GhosttyCallbackException e = assertThrows(GhosttyCallbackException.class, () -> t.write("\u0007"));
            assertInstanceOf(IllegalStateException.class, e.getCause());
            t.effects().onBell(() -> t.withLock(t::columns));
            e = assertThrows(GhosttyCallbackException.class, () -> t.write("\u0007"));
            assertInstanceOf(IllegalStateException.class, e.getCause());
            t.effects().onBell(t::close);
            e = assertThrows(GhosttyCallbackException.class, () -> t.write("\u0007"));
            assertInstanceOf(IllegalStateException.class, e.getCause());
            assertFalse(t.isClosed());
        }
    }
}

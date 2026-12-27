package dk.xam.ghostty.javafx;

import dk.xam.ghostty.terminal.TerminalSize;
import dk.xam.ghostty.vt.GhosttyTerminal;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.SnapshotParameters;
import javafx.scene.transform.Scale;
import javafx.util.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import javafx.scene.text.Font;
import org.junit.jupiter.api.Test;

import static javafx.scene.input.MouseEvent.*;
import static dk.xam.ghostty.javafx.TerminalMouseTest.pointer;
import static org.junit.jupiter.api.Assertions.*;

class TerminalViewTest {
    @BeforeAll static void start() {
        KittyPng.install();
        Platform.startup(() -> {});
    }
    @AfterAll static void stop() { Platform.exit(); }

    @Test void selectionColorsFollowTheNativeRectangleAndRepaintWithoutNewOutput() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var t = GhosttyTerminal.create(12, 4); var view = new TerminalView(t)) {
                t.write("\033[?25l| foo\r\n|   bar\r\n| end");
                view.refresh();
                int w = (int) view.cellWidth(), h = (int) view.cellHeight();
                var mouse = view.mouse();
                var shape = dk.xam.ghostty.terminal.SelectionGesture.Shape.MARGIN;
                assertTrue(mouse.select(pointer(MOUSE_PRESSED, 2*w+1, 1), shape));
                assertTrue(mouse.select(pointer(MOUSE_DRAGGED, 1, 2*h+1)));
                assertTrue(mouse.select(pointer(MOUSE_RELEASED, 1, 2*h+1)));
                assertEquals("foo\n  bar\nend", t.selection().text());
                view.setSelectionColors(0xffffff, 0x007733);
                var pixels = view.snapshot(null, null).getPixelReader();
                assertNotEquals(0xff007733, pixels.getArgb(w+1, h+1));
                assertEquals(0xff007733, pixels.getArgb(2*w+1, h+1));
                view.setSelectionColors(0xffffff, 0x552288);
                assertEquals(0xff552288, view.snapshot(null, null).getPixelReader().getArgb(2*w+1, h+1));
            }
            return null;
        });
        Platform.runLater(test);
        test.get(10, TimeUnit.SECONDS);
    }

    @Test void regionFitsContentAndKeepsPointerCoordinatesRelativeToGrid() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var t = GhosttyTerminal.create(80, 24); var view = new TerminalView(t)) {
                int w = (int) view.cellWidth(), h = (int) view.cellHeight();
                var root = new javafx.scene.layout.BorderPane(view);
                new javafx.scene.Scene(root);
                view.setStyle("-fx-padding: 7px 3px 4px 11px; -fx-border-width: 1px; -fx-border-color: red");
                root.applyCss();
                assertEquals(80 * w + 16, view.prefWidth(-1));
                assertEquals(24 * h + 13, view.prefHeight(-1));
                var sizes = new java.util.ArrayList<TerminalSize>();
                view.setOnTerminalResize(sizes::add);
                root.resize(12 * w + 17, 4 * h + 14);
                root.layout();
                assertEquals(12, t.columns());
                assertEquals(4, t.rows());
                assertEquals(java.util.List.of(new TerminalSize(12, 4, w, h)), sizes);
                t.write("\033[?1003h\033[?1006h\033[?1016h\033[48;2;200;30;20m ");
                view.refresh();
                assertEquals(0xffc81e14, view.snapshot(null, null).getPixelReader().getArgb(12, 8));
                assertEquals("\033[<35;3;4M", move(view.mouse(), 12 + 3, 8 + 4));
                root.resize(12 * w + 18, 4 * h + 14);
                root.layout();
                assertEquals(1, sizes.size(), "sub-cell resize");
                view.setAutoResize(false);
                root.resize(6 * w + 16, 2 * h + 13);
                root.layout();
                assertEquals(6 * w + 16, view.snapshot(null, null).getWidth(), "fixed grid must clip");
                view.resize(0, 0);
                view.layout();
                assertEquals(0, view.getBoundsInLocal().getWidth(), "collapsed pane must not paint over its neighbor");
                root.resize(20 * w + 16, 8 * h + 13);
                root.layout();
                assertEquals(12, t.columns());
                assertEquals(1, sizes.size());
                view.setAutoResize(true);
                root.layout();
                assertEquals(20, t.columns());
                assertEquals(8, t.rows());
                view.setFontSize(24);
                root.layout();
                assertEquals((int) (20 * w / view.cellWidth()), t.columns());
                assertEquals(3, sizes.size());
            }
            return null;
        });
        Platform.runLater(test);
        test.get(15, TimeUnit.SECONDS);
    }

    @Test void physicalSizingTracksScaleWithoutChangingTheLogicalGrid() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var t = GhosttyTerminal.create(80, 24); var view = new TerminalView(t)) {
                int w = (int) view.cellWidth(), h = (int) view.cellHeight();
                var sizes = new java.util.ArrayList<TerminalSize>();
                view.setOnTerminalResize(sizes::add);
                view.setPadding(new javafx.geometry.Insets(5, 0, 0, 7));
                assertTrue(view.isPhysicalPixels());
                view.setPhysicalPixels(false);
                view.outputScaleChanged(2, 2);
                view.resize(12*w + 8, 4*h + 6);
                view.layout();
                assertEquals(new TerminalSize(12, 4, w, h), sizes.getLast());
                var mouse = view.mouse();
                view.setPhysicalPixels(true);
                view.layout();
                assertEquals(new TerminalSize(12, 4, 2*w, 2*h), sizes.getLast());
                var out = new java.io.ByteArrayOutputStream();
                t.effects().onWritePty(out::writeBytes);
                t.write("\033[?1003h\033[?1006h\033[?1016h\033[16t\033[14t");
                assertEquals("\033[6;" + 2*h + ";" + 2*w + "t\033[4;" + 8*h + ";" + 24*w + "t", out.toString());
                assertEquals("\033[<35;30;50M", move(mouse, 7 + 15, 5 + 25));

                view.outputScaleChanged(1.25, 1.5);
                view.layout();
                int cw = (int) Math.round(w * 1.25), ch = (int) Math.round(h * 1.5);
                assertEquals(new TerminalSize(12, 4, cw, ch), sizes.getLast());
                assertEquals("\033[<35;" + 2*cw + ";" + 2*ch + "M", move(mouse, 7 + 2*w, 5 + 2*h));
                view.resize(0, 0);
                view.outputScaleChanged(2, 2);
                view.layout();
                assertEquals(3, sizes.size());
                view.resize(12*w + 8, 4*h + 6);
                view.setFontSize(24);
                view.layout();
                var zoom = sizes.getLast();
                assertEquals(zoom.columns() * 2 * view.cellWidth(), zoom.widthPx());
                assertEquals(zoom.rows() * 2 * view.cellHeight(), zoom.heightPx());
                view.setAutoResize(false);
                view.outputScaleChanged(1, 1);
                view.layout();
                assertEquals(4, sizes.size());
            }
            return null;
        });
        Platform.runLater(test);
        test.get(15, TimeUnit.SECONDS);
    }

    @Test void smoothLocalWheelSettlesAndNeverReplaysTicksIntoAnApplication() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var t = GhosttyTerminal.create(8, 3); var view = new TerminalView(t)) {
                view.setSmoothScrolling(true);
                var out = new java.io.ByteArrayOutputStream();
                view.setMouseTarget(out::writeBytes);
                t.write("row\r\n".repeat(12));
                view.refresh();
                var history = t.scrollback();
                long bottom = history.scrollbar().offset();
                view.fireEvent(TerminalMouseTest.pixels(40, 40, false));
                assertEquals(bottom, history.scrollbar().offset(), "notch must not jump immediately");
                waitForTicks(400);
                assertEquals(bottom - 1, history.scrollbar().offset());
                assertEquals(0, view.scrollOffset());
                view.fireEvent(TerminalMouseTest.pixels(view.cellHeight() / 2, 60, true));
                assertEquals(Math.round(view.cellHeight() / 2), view.scrollOffset());
                view.fireEvent(TerminalMouseTest.pixels(40, 40, false));
                t.write("\033[?1000h\033[?1006h");
                waitForTicks(100);
                assertEquals(0, out.size());
                assertEquals(bottom - 2, history.scrollbar().offset());
                view.fireEvent(TerminalMouseTest.pixels(40, 40, false));
                assertTrue(out.toString().startsWith("\033[<64;"));
                view.setSmoothScrolling(false);
                assertEquals(0, view.scrollOffset());
            }
            return null;
        });
        Platform.runLater(test);
        test.get(15, TimeUnit.SECONDS);
    }

    @Test void aPartialScrollShowsTheNextRowWithoutResizingOrLeavingABlankStrip() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var t = GhosttyTerminal.create(8, 3); var view = new TerminalView(t)) {
                int w = (int) view.cellWidth(), h = (int) view.cellHeight();
                view.resize(8*w, 3*h);
                view.layout();
                t.write("\033[?25l\033[41m        \r\n\033[42m        \r\n\033[43m        \r\n\033[44m        ");
                view.refresh();
                var before = view.snapshot(null, null).getPixelReader();
                int green = before.getArgb(1, 1), blue = before.getArgb(1, 3*h-1);
                assertNotEquals(green, blue);
                view.scrollBy(-0.5);
                var frame = view.snapshot(null, null);
                assertEquals(3*h, frame.getHeight());
                assertEquals(3*h, view.prefHeight(-1));
                assertEquals(3, t.rows());
                assertEquals(0, t.scrollback().scrollbar().offset());
                var px = frame.getPixelReader();
                assertNotEquals(green, px.getArgb(1, 1));
                assertEquals(green, px.getArgb(1, h-1));
                assertEquals(blue, px.getArgb(1, 3*h-1));
                assertEquals(Math.round(h * 0.5), view.scrollOffset());
                view.scrollBy(0.5);
                assertTrue(t.scrollback().viewportAtBottom());
                assertEquals(green, view.snapshot(null, null).getPixelReader().getArgb(1, 1));
                view.scrollBy(-0.25);
                t.scrollback().scrollToBottom();
                view.refresh();
                assertEquals(0, view.scrollOffset());
                view.scrollBy(-100);
                assertEquals(0, view.scrollOffset());
                assertEquals(0, t.scrollback().scrollbar().offset());
            }
            return null;
        });
        Platform.runLater(test);
        test.get(15, TimeUnit.SECONDS);
    }

    @Test void fixedViewForwardsClicksInSharedPixelsWithoutChangingCellQueries() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var t = GhosttyTerminal.create(80, 24)) {
                t.resize(80, 24, 8, 16);
                var out = new java.io.ByteArrayOutputStream();
                t.effects().onWritePty(out::writeBytes);
                try (var view = new TerminalView(t)) {
                    view.setAutoResize(false);
                    view.setMouseTarget(out::writeBytes);
                    view.setFontSize(24);
                    t.write("\033[?1002h\033[?1016h\033[16t");
                    double x = 40.5 * view.cellWidth(), y = 12.5 * view.cellHeight();
                    view.fireEvent(pointer(MOUSE_PRESSED, x, y));
                    view.fireEvent(pointer(MOUSE_RELEASED, x, y));
                    assertEquals("\033[6;16;8t\033[<0;324;200M\033[<0;324;200m", out.toString());

                    out.reset();
                    t.resize(80, 24, 10, 20);
                    view.refresh();
                    view.fireEvent(pointer(MOUSE_PRESSED, x, y));
                    view.setMouseTarget(null);
                    view.fireEvent(pointer(MOUSE_RELEASED, x, y));
                    assertEquals("\033[<0;405;250M", out.toString());
                }
            }
            return null;
        });
        Platform.runLater(test);
        test.get(15, TimeUnit.SECONDS);
    }

    @Test void kittyPngRepliesAndPreservesStraightAlpha() {
        try (var t = GhosttyTerminal.create(8, 4)) {
            t.graphics().setStorageLimit(1024 * 1024);
            var replies = new java.io.ByteArrayOutputStream();
            t.effects().onWritePty(replies::writeBytes);
            t.write("\033_Ga=t,f=100,i=42;bm90LXBuZw==\033\\");
            assertTrue(replies.toString().contains("EINVAL"));
            assertTrue(t.graphics().image(42).isEmpty());
            replies.reset();
            t.write("\033_Ga=t,f=100,i=42;iVBORw0KGgoAAAANSUhEUgAAAAIAAAABCAYAAAD0In+KAAAAEUlEQVR4nGP4z8Dwn1tMsQEADiwCwfgI+K0AAAAASUVORK5CYII=\033\\");
            assertEquals("\033_Gi=42;OK\033\\", replies.toString());
            var image = t.graphics().image(42).orElseThrow();
            assertEquals(2, image.width());
            assertEquals(1, image.height());
            assertArrayEquals(new byte[]{-1, 0, 0, -1, 11, 22, 33, -128},
                    t.graphics().copyPixels(42).orElseThrow());
        }
    }

    @Test void kittyPlaceholderRowsFollowTextAndDisappearOnDeletion() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var t = GhosttyTerminal.create(8, 4);
                 var view = new TerminalView(t)) {
                int w = (int) view.cellWidth(), h = (int) view.cellHeight();
                t.resize(8, 4, w, h);
                t.graphics().setStorageLimit(1024 * 1024);
                // Red top half, blue bottom half. Foreground encodes image 42, underline placement 7.
                t.write("\033[?25l\033_Ga=T,U=1,i=42,p=7,c=2,r=2,s=1,v=2,f=24;/wAAAAD/\033\\");
                String marker = Character.toString(0x10eeee);
                t.write("\033[38;2;0;0;42;58;2;0;0;7m\033[2;2H" + marker + "\u0305\u0305" + marker
                        + "\033[3;2H" + marker + "\u030d\u0305" + marker + "\033[0m");
                view.refresh();
                var pixels = view.snapshot(null, null).getPixelReader();
                int bg = pixels.getArgb(0, 0);
                assertEquals(0xffff0000, pixels.getArgb(2 * w, h + h / 2));
                assertEquals(0xff0000ff, pixels.getArgb(2 * w, 2 * h + h / 2));
                t.write("\033[S");
                view.refresh();
                pixels = view.snapshot(null, null).getPixelReader();
                assertEquals(0xff0000ff, pixels.getArgb(2 * w, h + h / 2));
                assertEquals(bg, pixels.getArgb(2 * w, 2 * h + h / 2));
                t.write("\033_Ga=d,d=I,i=42\033\\");
                assertTrue(t.graphics().image(42).isEmpty());
                view.refresh();
                pixels = view.snapshot(null, null).getPixelReader();
                for (int y = 0; y < 2 * h; y++)
                    for (int x = w; x < 3 * w; x++) assertEquals(bg, pixels.getArgb(x, y));
            }
            return null;
        });
        Platform.runLater(test);
        test.get(10, TimeUnit.SECONDS);
    }

    @Test void kittyTextureRetentionLimitsBothPixelsAndEntryCount() {
        var textures = new java.util.HashMap<Integer, TerminalView.Texture>();
        var tile = new javafx.scene.image.WritableImage(512, 512);
        for (int id = 1; id <= 130; id++) textures.put(id, new TerminalView.Texture(id, tile));
        assertEquals(16, TerminalView.retainTextures(textures).size());
        var dot = new javafx.scene.image.WritableImage(1, 1);
        textures.replaceAll((id, _) -> new TerminalView.Texture(id, dot));
        assertEquals(128, TerminalView.retainTextures(textures).size());
    }

    @Test void kittyTexturesFollowPixelGenerationsNotPlacementChanges() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var t = GhosttyTerminal.create(8, 4);
                 var view = new TerminalView(t)) {
                int w = (int) view.cellWidth(), h = (int) view.cellHeight();
                t.resize(8, 4, w, h);
                t.graphics().setStorageLimit(1024 * 1024);
                String put = "\033_Ga=T,i=1,p=1,C=1,q=2,c=2,r=1,s=2,v=2,f=24;";
                t.write("\033[?25l\033[2;2H" + put + "/wAA/wAA/wAA/wAA\033\\");
                view.refresh();
                var red = view.cachedTexture(1);
                assertNotNull(red);
                t.write("\033[S");
                view.refresh();
                assertEquals(0xffff0000, view.snapshot(null, null).getPixelReader().getArgb(2 * w, h / 2));
                assertSame(red, view.cachedTexture(1));
                t.resize(10, 4, w, h);
                view.refresh();
                assertSame(red, view.cachedTexture(1));
                t.write("\033[1;2H" + put + "AP8AAP8AAP8AAP8A\033\\");
                view.refresh();
                assertNotSame(red, view.cachedTexture(1));
                assertEquals(0xff00ff00, view.snapshot(null, null).getPixelReader().getArgb(2 * w, h / 2));
                t.write("\033_Ga=d,d=I,i=1\033\\");
                view.refresh();
                assertNull(view.cachedTexture(1));
                t.write(put + "/wAA/wAA/wAA/wAA\033\\");
                view.refresh();
                assertNotNull(view.cachedTexture(1));
                t.reset();
                view.refresh();
                assertNull(view.cachedTexture(1));
            }
            return null;
        });
        Platform.runLater(test);
        test.get(10, TimeUnit.SECONDS);
    }

    @Test void kittyThinSlicesDoNotStretchToWholeCells() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var t = GhosttyTerminal.create(8, 4);
                 var view = new TerminalView(t)) {
                int w = (int) view.cellWidth(), h = (int) view.cellHeight();
                t.resize(8, 4, w, h);
                t.graphics().setStorageLimit(1024 * 1024);
                byte[] red = new byte[8 * 8 * 3];
                for (int i = 0; i < red.length; i += 3) red[i] = -1;
                t.write("\033[?25l\033_Ga=t,i=1,f=24,s=8,v=8;"
                        + java.util.Base64.getEncoder().encodeToString(red) + "\033\\");
                t.write("\033[2;2H\033_Ga=p,i=1,y=2,h=3\033\\");
                t.write("\033[3;3H\033_Ga=p,i=1,x=2,w=2\033\\");
                view.refresh();
                var pixels = view.snapshot(null, null).getPixelReader();
                int bg = pixels.getArgb(0, 0);
                assertEquals(0xffff0000, pixels.getArgb(w + 1, h + 2));
                assertEquals(bg, pixels.getArgb(w + 1, h + 3));
                assertEquals(0xffff0000, pixels.getArgb(2 * w + 1, 2 * h + 1));
                assertEquals(bg, pixels.getArgb(2 * w + 2, 2 * h + 1));

                view.resize(8 * w, 4 * h);
                view.outputScaleChanged(2, 2);
                view.layout();
                t.write("\033[1;1H\033_Ga=p,i=1,X=4,Y=6\033\\");
                view.refresh();
                pixels = view.snapshot(null, null).getPixelReader();
                assertEquals(bg, pixels.getArgb(1, 3));
                assertEquals(0xffff0000, pixels.getArgb(2, 3));
                assertEquals(0xffff0000, pixels.getArgb(5, 6));
                assertEquals(bg, pixels.getArgb(6, 7));
            }
            return null;
        });
        Platform.runLater(test);
        test.get(10, TimeUnit.SECONDS);
    }

    @Test void kittyReplacementAndDeletionReachTheCanvas() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var t = GhosttyTerminal.create(8, 4);
                 var view = new TerminalView(t)) {
                int w = (int) view.cellWidth(), h = (int) view.cellHeight();
                t.resize(8, 4, w * 2, h * 2);
                t.graphics().setStorageLimit(1024 * 1024);
                t.write("\033[?25l\033[2;2H");
                view.refresh();
                int bg = view.snapshot(null, null).getPixelReader().getArgb(w * 2, h * 2);
                String header = "\033_Ga=T,i=1,p=1,C=1,q=2,c=2,r=2,s=1,v=1,";
                t.write(header + "f=24;/wAA\033\\");
                view.refresh();
                var pixels = view.snapshot(null, null).getPixelReader();
                assertEquals(0xffff0000, pixels.getArgb(w * 2, h * 2));
                assertEquals(bg, pixels.getArgb(w * 4, h * 2));
                t.write(header + "f=32;AP8A/w==\033\\");
                view.refresh();
                assertEquals(0xff00ff00, view.snapshot(null, null).getPixelReader().getArgb(w * 2, h * 2));
                t.write("\033_Ga=d,d=A\033\\");
                view.refresh();
                assertEquals(bg, view.snapshot(null, null).getPixelReader().getArgb(w * 2, h * 2));
            }
            return null;
        });
        Platform.runLater(test);
        test.get(10, TimeUnit.SECONDS);
    }

    private static void waitForTicks() {
        waitForTicks(300);
    }

    private static void waitForTicks(int millis) {
        var pause = new PauseTransition(Duration.millis(millis));
        pause.setOnFinished(_ -> Platform.exitNestedEventLoop(pause, null));
        pause.play();
        Platform.enterNestedEventLoop(pause);
    }

    @Test void linksAreLazyAndBoundToTheDisplayedFrame() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var t = GhosttyTerminal.create(20, 6);
                 var view = new TerminalView(t)) {
                var links = view.links();
                var opened = new java.util.ArrayList<String>();
                links.setOnHyperlink(opened::add);
                links.addMatcher(TerminalLinks.URL, m -> opened.add(m.group()));
                links.addMatcher(TerminalLinks.PATH, m -> opened.add(m.group()));
                links.addMatcher(java.util.regex.Pattern.compile("#(\\d+)"), m -> opened.add(m.group(1)));
                t.write("界e\u0301 https://example.com/a.\r\nsrc/App.java:42:3\r\nC:\\src\\A.java:2 #17");
                view.refresh();
                var url = links.hoverAt(0, 1);
                var underline = (javafx.scene.shape.Path) view.lookup("Path");
                assertEquals(4, underline.getElements().size());
                assertEquals("https://example.com/a", url.target());
                assertEquals(4, url.startColumn());
                assertSame(url, links.at(4, 0));
                assertNull(links.at(5, 1));
                assertTrue(url.activate());
                assertTrue(links.at(1, 2).activate());
                assertTrue(links.at(3, 3).activate());
                assertTrue(links.at(17, 3).activate());
                assertEquals(java.util.List.of("https://example.com/a", "src/App.java:42:3", "C:\\src\\A.java:2", "17"), opened);
                t.write("\033[H\033[2J\033]8;;custom:first\007https://fake.io\033]8;;\007");
                view.refresh();
                assertTrue(underline.getElements().isEmpty());
                assertFalse(url.activate());
                var explicit = links.at(1, 0);
                assertEquals("custom:first", explicit.target());
                assertSame(explicit, links.at(14, 0));
                assertTrue(explicit.activate());
                t.write("\033[?2026h\r\033]8;;custom:second\007https://fake.io\033]8;;\007");
                view.refresh();
                assertFalse(explicit.activate());
                t.write("\033[?2026l");
                view.refresh();
                assertEquals("custom:second", links.at(0, 0).target());
                links.setOnHyperlink(null);
                assertNull(links.at(0, 0));
                t.write("\033[?1049h\033[H");
                view.refresh();
                assertNull(links.at(0, 0));
                assertEquals(5, opened.size());

                t.write("\033[?1049l\033[H\033[2J\033]8;;wide\007界\033]8;;\007");
                links.setOnHyperlink(opened::add);
                view.refresh();
                assertEquals("wide", links.at(1, 0).target());
                assertEquals(1, links.at(0, 0).endColumn());
                t.write("\033[H\033[2Jhttps://a.org\r\n" + "next\r\n".repeat(12));
                view.refresh();
                assertNull(links.at(0, 0));
                t.scrollback().scrollToTop();
                view.refresh();
                assertEquals("https://a.org", links.at(1, 0).target());
                t.scrollback().scrollToBottom();
                t.write("\033[H\033[2J" + "https://a.org/" + "x".repeat(110));
                t.scrollback().scrollBy(-1);
                view.refresh();
                assertNull(links.at(0, 0), "never activate a truncated target");
            }
            return null;
        });
        Platform.runLater(test);
        test.get(10, TimeUnit.SECONDS);
    }

    @Test void cssReflowsTheGridAndKeepsCursorAndMouseAligned() throws Exception {
        var test = new FutureTask<Void>(() -> {
            Platform.setImplicitExit(false);
            var stage = new javafx.stage.Stage();
            try (var t = GhosttyTerminal.create(8, 3)) {
                t.setDefaultColors(0xffffff, 0);
                t.setDefaultCursorColor(0x00ff00);
                t.write("\033[?1003h\033[?1006h\033[4m \033[0m\033[6 q");
                try (var view = new TerminalView(t, Font.font("Monospaced", 16))) {
                    var mouse = view.mouse();
                    view.setAutoResize(false);
                    var root = new javafx.scene.layout.StackPane(view);
                    stage.setScene(new javafx.scene.Scene(root));
                    stage.show();
                    stage.requestFocus();
                    view.requestFocus();
                    waitForTicks(80);
                    int w = (int) view.cellWidth(), h = (int) view.cellHeight();
                    view.setStyle("-gt-cell-width-adjust: 3px; -gt-cell-height-adjust: 5px;"
                            + "-gt-cursor-thickness: 4px; -gt-decoration-thickness: 2px; -gt-underline-offset: -2px;");
                    root.applyCss();
                    root.layout();
                    assertEquals(w + 3, view.cellWidth());
                    assertEquals(h + 5, view.cellHeight());
                    var image = view.snapshot(null, null);
                    assertEquals(8 * (w + 3), view.prefWidth(-1));
                    assertEquals(view.getWidth(), image.getWidth());
                    var px = image.getPixelReader();
                    assertEquals(0xff00ff00, px.getArgb(w + 6, 1));
                    assertEquals(0xff000000, px.getArgb(w + 7, 1));
                    assertEquals(0xffffffff, px.getArgb(1, h));
                    assertEquals(0xffffffff, px.getArgb(1, h + 1));
                    assertEquals("\033[<35;5;3M", move(mouse, (w+3)*4, (h+5)*2));
                    view.setStyle("");
                    root.applyCss();
                    root.layout();
                    assertEquals(w, view.cellWidth());
                    assertEquals(h, view.cellHeight());
                }
            } finally {
                stage.close();
            }
            return null;
        });
        Platform.runLater(test);
        test.get(10, TimeUnit.SECONDS);
    }

    @Test void blocksAndDoubleRulesMeetWithoutFontBearings() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var t = GhosttyTerminal.create(8, 3)) {
                t.setDefaultColors(0xffffff, 0);
                t.write("\033[?25l██▀▄▌▐▚▒\r\n═══");
                try (var view = new TerminalView(t, Font.font("Serif", 18))) {
                    int w = (int) view.cellWidth(), h = (int) view.cellHeight();
                    var px = view.snapshot(null, null).getPixelReader();
                    for (int x = 0; x < 2*w; x++) for (int y = 0; y < h; y++)
                        assertEquals(0xffffffff, px.getArgb(x, y), "full block gap");
                    for (int x = 0; x < 3*w; x++) {
                        assertEquals(0xffffffff, px.getArgb(x,h+h/2-1));
                        assertEquals(0xff000000, px.getArgb(x,h+h/2));
                        assertEquals(0xffffffff, px.getArgb(x,h+h/2+1));
                    }
                    assertEquals(0xffffffff, px.getArgb(2*w,0));
                    assertEquals(0xff000000, px.getArgb(2*w,h-1));
                    assertEquals(0xffffffff, px.getArgb(6*w,0));
                    assertEquals(0xff000000, px.getArgb(7*w-1,0));
                    assertEquals(0xffffffff, px.getArgb(7*w-1,h-1));
                    assertEquals(0.5, px.getColor(7*w,0).getRed(), 0.01);
                }
            }
            return null;
        });
        Platform.runLater(test);
        test.get(10, TimeUnit.SECONDS);
    }

    @Test void codepointMappingOverridesOneClusterWithoutMovingItsNeighbor() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var t = GhosttyTerminal.create(8, 3)) {
                t.setDefaultColors(0xffffff, 0);
                t.write("\033[1mM\u0301\033[0;44mX");
                try (var view = new TerminalView(t, Font.font("Monospaced", 20))) {
                    var before = view.snapshot(null, null).getPixelReader();
                    var small = Font.font("Serif", 10);
                    view.setGlyphFontResolver((cp, face) -> {
                        if (cp != 'M') return null;
                        assertEquals(view.fonts().bold(), face);
                        return small;
                    });
                    var after = view.snapshot(null, null).getPixelReader();
                    view.setGlyphFontResolver(null);
                    var restored = view.snapshot(null, null).getPixelReader();
                    int w = (int) view.cellWidth();
                    boolean changed = false;
                    for (int y = 0; y < view.cellHeight(); y++) for (int x = 0; x < 2*w; x++) {
                        int original = before.getArgb(x, y);
                        if (x < w) changed |= original != after.getArgb(x, y);
                        else assertEquals(original, after.getArgb(x, y));
                        assertEquals(original, restored.getArgb(x, y));
                    }
                    assertTrue(changed);
                    assertEquals(2, view.cursor().x());
                }
            }
            return null;
        });
        Platform.runLater(test);
        test.get(10, TimeUnit.SECONDS);
    }

    @Test void nerdFontStylesStayInTheRequestedFamily() {
        var family = "JetBrainsMono Nerd Font Mono";
        org.junit.jupiter.api.Assumptions.assumeTrue(Font.getFontNames(family).containsAll(java.util.List.of(
                "JetBrainsMono NFM Regular", "JetBrainsMono NFM Italic", "JetBrainsMono NFM Bold", "JetBrainsMono NFM Bold Italic")));
        var font = new Font("JetBrainsMono NFM Regular", 15);
        var faces = TerminalFonts.of(font);
        assertEquals("JetBrainsMono NFM Italic", faces.italic().getName());
        assertEquals("JetBrainsMono NFM Bold", faces.bold().getName());
        assertEquals("JetBrainsMono NFM Bold Italic", faces.boldItalic().getName());
    }

    @Test void fontPolicyIsPerViewAndOnlyRunsWhenChoosingASize() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var t = GhosttyTerminal.create(12, 3)) {
                try (var view = new TerminalView(t)) {
                    assertEquals(15, view.fonts().regular().getSize());
                }
                var sizes = new java.util.ArrayList<Double>();
                try (var view = new TerminalView(t, 12, size -> {
                    sizes.add(size);
                    var regular = Font.font("Monospaced", size);
                    var accent = Font.font("Serif", size);
                    return new TerminalFonts(regular, regular, accent, accent);
                })) {
                    t.write("\033[3mitalic\033[1m bold");
                    view.refresh();
                    assertEquals(java.util.List.of(12.0), sizes);
                    double height = view.cellHeight();
                    view.setFontSize(24);
                    assertTrue(view.cellHeight() > height);
                    assertEquals(Font.font("Serif", 24), view.fonts().italic());
                    assertEquals(java.util.List.of(12.0, 24.0), sizes);
                    assertThrows(IllegalArgumentException.class, () -> view.setFontSize(Double.NaN));
                }
            }
            return null;
        });
        Platform.runLater(test);
        test.get(10, TimeUnit.SECONDS);
    }

    @Test void paletteOverridesAndDecorationsChangePixels() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var t = GhosttyTerminal.create(12, 3)) {
                t.setDefaultColors(0xffffff, 0);
                t.write("\033[?25l\033[41m \033[0;7m \033[0;2;4m \033[0;4:2;58:2::0:255:0m \033[0;53;9m ");
                try (var view = new TerminalView(t, Font.font("Monospaced", 16))) {
                    int w = (int) view.cellWidth(), h = (int) view.cellHeight();
                    var palette = new int[256];
                    palette[1] = 0xff0000;
                    t.setDefaultPalette(palette);
                    view.refresh();
                    assertEquals(0xffff0000, pixel(view));
                    t.write("\033]4;1;#0000ff\007");
                    view.refresh();
                    var px = view.snapshot(null, null).getPixelReader();
                    assertEquals(0xff0000ff, px.getArgb(1,1));
                    assertEquals(0xffffffff, px.getArgb(w+1,1));
                    assertEquals(0xff7f7f7f, px.getArgb(2*w+1,h-2));
                    assertEquals(0xff00ff00, px.getArgb(3*w+1,h-2));
                    assertEquals(0xff00ff00, px.getArgb(3*w+1,h-4));
                    assertEquals(0xffffffff, px.getArgb(4*w+1,0));
                    assertEquals(0xffffffff, px.getArgb(4*w+1,h/2));
                    t.write("\033]10;#ff33cc\007\033]11;#112233\007");
                    view.refresh();
                    px = view.snapshot(null, null).getPixelReader();
                    assertEquals(0xff112233, px.getArgb(1,h+1));
                    assertEquals(0xffff33cc, px.getArgb(w+1,1));
                }
            }
            return null;
        });
        Platform.runLater(test);
        test.get(10, TimeUnit.SECONDS);
    }

    @Test void blinkOnlyRunsForFocusedVisibleContent() throws Exception {
        var test = new FutureTask<Void>(() -> {
            Platform.setImplicitExit(false);
            var stage = new javafx.stage.Stage();
            try (var t = GhosttyTerminal.create(8, 3);
                 var view = new TerminalView(t, Font.font("Monospaced", 16))) {
                t.setDefaultColors(0xffffff, 0);
                t.write("\033[1 q");
                view.refresh();
                assertFalse(view.blinking());
                stage.setScene(new javafx.scene.Scene(new javafx.scene.Group(view)));
                stage.show();
                stage.requestFocus();
                view.requestFocus();
                waitForTicks(80);
                assertTrue(view.isFocused());
                assertTrue(view.blinking());
                t.write("\033[2 q");
                view.refresh();
                assertFalse(view.blinking());
                t.write("\033[5;4mX\033[2mX");
                view.refresh();
                assertTrue(view.blinking());
                waitForTicks(600);
                var low = view.snapshot(null, null).getPixelReader();
                int baseline = (int) view.cellHeight() - 2;
                int level = low.getArgb(1, baseline) & 255;
                assertTrue(level == 127 || level == 128, "blink should dim, got " + level);
                assertEquals(0xff000000, low.getArgb((int)view.cellWidth()+1, baseline), "already faint");
                stage.getScene().getRoot().requestFocus();
                assertFalse(view.blinking());
                assertEquals(0xffffffff, view.snapshot(null, null).getPixelReader().getArgb(1, (int)view.cellHeight()-2));
                view.requestFocus();
                assertTrue(view.blinking());
                view.close();
                assertFalse(view.blinking());
            } finally {
                stage.close();
            }
            return null;
        });
        Platform.runLater(test);
        test.get(10, TimeUnit.SECONDS);
    }

    @Test void cursorOnlyMovementAndStyleChangesRepaintWithoutNewText() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var t = GhosttyTerminal.create(8, 3)) {
                t.setDefaultColors(0xffffff, 0);
                t.setDefaultCursorColor(0x00ff00);
                t.write("\033[2 q");
                try (var view = new TerminalView(t, Font.font("Monospaced", 16))) {
                    int w = (int) view.cellWidth(), h = (int) view.cellHeight();
                    assertEquals(0xff00ff00, view.snapshot(null, null).getPixelReader().getArgb(w/2, h/2));
                    t.write("\033[2;3H\033[6 q");
                    view.refresh();
                    var px = view.snapshot(null, null).getPixelReader();
                    assertEquals(0xff000000, px.getArgb(w/2, h/2));
                    assertEquals(0xff00ff00, px.getArgb(2*w, h+1));
                    assertEquals(0xff000000, px.getArgb(2*w+w/2, h+1));
                    t.write("\033[?25l\033[2;5H");
                    view.refresh();
                    assertFalse(view.cursor().visible());
                    assertEquals(4, view.cursor().x());
                    assertEquals(1, view.cursor().y());
                }
            }
            return null;
        });
        Platform.runLater(test);
        test.get(10, TimeUnit.SECONDS);
    }

    @Test void pasteResolvesFormatsBeforeAsyncCompletionAndStaysWithItsTarget() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var t = GhosttyTerminal.create(8, 3);
                 var view = new TerminalView(t, Font.font("Monospaced", 15))) {
                var sent = new java.util.ArrayList<String>();
                var pending = new java.util.ArrayList<java.util.function.Consumer<String>>();
                view.setPasteTarget(bytes -> {
                    assertTrue(Platform.isFxApplicationThread());
                    sent.add(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
                }, _ -> false);
                var content = new javafx.scene.input.ClipboardContent();
                content.putString("plain");
                content.putHtml("<b>rich</b>");
                javafx.scene.input.Clipboard.getSystemClipboard().setContent(content);
                view.pasteClipboard();
                view.setPasteHandler((source, finish) -> {
                    assertEquals("<b>rich</b>", source.getHtml());
                    pending.add(finish);
                });
                view.pasteClipboard();
                t.write("\033[?2004h");
                Thread.startVirtualThread(() -> pending.getFirst().accept("rich")).join();
                waitForTicks(50);
                view.pasteText("unsafe\n");
                assertEquals(java.util.List.of("plain", "\033[200~rich\033[201~"), sent);
                view.pasteClipboard();
                view.setPasteTarget(_ -> fail("retargeted paste"), _ -> true);
                pending.getLast().accept("late");
                view.pasteClipboard();
                view.close();
                pending.getLast().accept("closed");
                assertEquals(2, sent.size());
            }
            return null;
        });
        Platform.runLater(test);
        test.get(10, TimeUnit.SECONDS);
    }

    @Test void appleColorEmojiJoinsRegionalIndicatorsInsideOneWideCell() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(Font.getFamilies().contains("Apple Color Emoji"));
        // Keep cold Java2D font discovery off the shared FX event loop, as in the pilot.
        var emoji = EmojiRenderer.create();
        assertTrue(emoji.isSupported());
        var fxThread = new java.util.concurrent.atomic.AtomicReference<Thread>();
        var test = new FutureTask<Void>(() -> {
            fxThread.set(Thread.currentThread());
            try (var t = GhosttyTerminal.create(8, 3)) {
                t.setDefaultColors(0xffffff, 0);
                t.write("\033[?2027h🇩🇰");
                try (var view = new TerminalView(t, Font.font("Monospaced", 18))) {
                    var original = view.snapshot(null, null);
                    view.setEmojiRenderer(emoji);
                    var px = view.snapshot(null, null).getPixelReader();
                    int red = 0;
                    for (int y = 0; y < view.cellHeight(); y++) {
                        for (int x = 0; x < view.cellWidth() * 2; x++) {
                            var color = px.getColor(x, y);
                            if (color.getRed() > 0.5 && color.getGreen() < 0.35) red++;
                        }
                    }
                    assertTrue(red > 10, "expected a red flag rather than two boxed letters");
                    view.setEmojiRenderer(null);
                    var restored = view.snapshot(null, null).getPixelReader();
                    for (int y = 0; y < view.cellHeight(); y++)
                        for (int x = 0; x < view.cellWidth() * 2; x++)
                            assertEquals(original.getPixelReader().getArgb(x, y), restored.getArgb(x, y));
                }
            }
            return null;
        });
        Platform.runLater(test);
        try {
            test.get(10, TimeUnit.SECONDS);
        } catch (java.util.concurrent.TimeoutException ignored) {
            // Keep the 10s diagnostic on slow Intel CI without abandoning a running FX task.
            var thread = fxThread.get();
            System.err.println("Emoji snapshot exceeded 10s: " + (thread == null ? "still queued" : thread));
            if (thread != null) for (var frame : thread.getStackTrace()) System.err.println("    at " + frame);
            test.get(30, TimeUnit.SECONDS);
        }
    }

    @Test void zoomKeepsTheNextGlyphCursorAndMouseOnTheNativeGrid() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var t = GhosttyTerminal.create(24, 3)) {
                t.setDefaultColors(0xffffff, 0);
                t.setDefaultCursorColor(0x00ff00);
                t.write("\033[?2027h\033[?1003h\033[?1006h");
                t.write("e\u0301界👩‍💻🇩🇰👍🏾\uE0B0");
                assertEquals(10, t.cursorX());
                t.write("\033[48;2;255;0;0mX\033[0m");
                assertEquals(11, t.cursorX());
                try (var view = new TerminalView(t, Font.font("Monospaced", 15))) {
                    var mouse = view.mouse();
                    for (int points : new int[]{15, 23, 12}) {
                        view.setFont(Font.font("Monospaced", points));
                        int w = (int) view.cellWidth(), h = (int) view.cellHeight();
                        for (double scale : new double[]{1, 2}) {
                            var params = new SnapshotParameters();
                            params.setTransform(new Scale(scale, scale));
                            var image = view.snapshot(params, null);
                            var px = image.getPixelReader();
                            int cw = (int) (w * scale), ch = (int) (h * scale);
                            assertEquals(cw * 24, image.getWidth());
                            // Scaled canvas snapshots interpolate at pixel boundaries.
                            assertEquals(0xffff0000, px.getArgb(10 * cw + 1, 0), "marker background");
                            assertEquals(0xff00ff00, px.getArgb(11 * cw + 1, ch - 1), "cursor start");
                            assertEquals(0xff000000, px.getArgb(12 * cw + 1, ch - 1), "cursor end");
                            boolean ink = false;
                            for (int y = 0; y < ch; y++) for (int x = 10 * cw; x < 11 * cw; x++)
                                ink |= (px.getArgb(x, y) & 0x00ffff) != 0;
                            assertTrue(ink, "missing X");
                        }
                        assertEquals("\033[<35;12;1M", move(mouse, 11 * w, 0));
                    }
                }
            }
            return null;
        });
        Platform.runLater(test);
        test.get(10, TimeUnit.SECONDS);
    }

    @Test void separatorsAndBoxRulesFillTheirCellsWithoutFontSupport() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var t = GhosttyTerminal.create(8, 4)) {
                t.setDefaultColors(0xffffff, 0);
                t.write("\033[?25l─────\r\n│\uE0B0\uE0B2\r\n│");
                try (var view = new TerminalView(t, Font.font("Monospaced", 15))) {
                    int w = (int) view.cellWidth(), h = (int) view.cellHeight();
                    var px = view.snapshot(null, null).getPixelReader();
                    for (int x = 0; x < w * 5; x++)
                        assertEquals(0xffffffff, px.getArgb(x, h / 2), "gap at x=" + x);
                    for (int y = h; y < 3 * h; y++)
                        assertEquals(0xffffffff, px.getArgb(w / 2, y), "gap at y=" + y);
                    assertEquals(0xffffffff, px.getArgb(w + 1, h + h / 2));
                    assertEquals(0xff000000, px.getArgb(2 * w - 1, h + 1));
                    assertEquals(0xffffffff, px.getArgb(3 * w - 2, h + h / 2));
                    assertEquals(0xff000000, px.getArgb(2 * w, h + 1));
                }
            }
            return null;
        });
        Platform.runLater(test);
        test.get(10, TimeUnit.SECONDS);
    }

    @Test void synchronizedOutputNeverPaintsIntermediateCells() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var t = GhosttyTerminal.create(8, 3);
                 var view = new TerminalView(t, Font.font("Monospaced", 16))) {
                t.write("\033[?25l\033[48;2;255;0;0m \r\033[?20");
                view.refresh();
                assertEquals(0xffff0000, pixel(view));
                t.write("26h\033[48;2;0;255;0m \r");
                view.refresh();
                assertEquals(0xffff0000, pixel(view), "intermediate green frame leaked");
                t.write("\033[?2026l\033[?2026h\033[48;2;0;0;255m \r\033[?202");
                view.refresh();
                assertEquals(0xffff0000, pixel(view));
                t.write("6l");
                view.refresh();
                assertEquals(0xff0000ff, pixel(view));
            }
            return null;
        });
        Platform.runLater(test);
        test.get(10, TimeUnit.SECONDS);
    }

    @Test void silentHoldTimesOutAndEofFlushesTheNextHoldImmediately() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var t = GhosttyTerminal.create(8, 3)) {
                t.write("\033[?25l\033[?2026h\033[48;2;255;0;0m \r");
                try (var view = new TerminalView(t, Font.font("Monospaced", 16))) {
                    view.mouse();
                    assertNotEquals(0xffff0000, pixel(view));
                    waitForTicks(1250);
                    assertEquals(0xffff0000, pixel(view));
                    t.write("\033[?2026l\033[?2026h\033[48;2;0;255;0m \r");
                    view.refresh();
                    assertEquals(0xffff0000, pixel(view));
                    view.finishOutput();
                    assertEquals(0xff00ff00, pixel(view));
                }
            }
            return null;
        });
        Platform.runLater(test);
        test.get(10, TimeUnit.SECONDS);
    }

    private static int pixel(TerminalView view) {
        return view.snapshot(null, null).getPixelReader().getArgb(1, 1);
    }

    @Test void heldDragScrollsAndExtendsUntilReleaseOrReentry() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var terminal = GhosttyTerminal.create(12, 4);
                 var view = new TerminalView(terminal, Font.font("Monospaced", 16))) {
                for (int i = 0; i < 50; i++) terminal.write("row" + i + "\r\n");
                var mouse = view.mouse();
                var history = terminal.scrollback();
                history.scrollToRow(20);
                view.refresh();
                double h = view.cellHeight();
                mouse.select(pointer(MOUSE_PRESSED, 0, h));
                mouse.select(pointer(MOUSE_DRAGGED, 0, -0.5));
                waitForTicks();
                long top = history.scrollbar().offset();
                assertTrue(top < 19, "held drag must scroll more than one row: " + top);
                assertTrue(terminal.selection().text().startsWith("row" + top + "\n"));
                assertTrue(terminal.selection().text().endsWith("\nr"));
                mouse.select(pointer(MOUSE_RELEASED, 0, -1));
                waitForTicks();
                assertEquals(top, history.scrollbar().offset());

                mouse.select(pointer(MOUSE_PRESSED, 0, h));
                mouse.select(pointer(MOUSE_DRAGGED, 0, 4 * h));
                waitForTicks();
                long down = history.scrollbar().offset();
                assertTrue(down > top + 1, "held drag down: " + down);
                assertTrue(terminal.selection().text().startsWith("row" + (top + 1) + "\n"));
                mouse.select(pointer(MOUSE_DRAGGED, 0, h));
                waitForTicks();
                assertEquals(down, history.scrollbar().offset());

                mouse.select(pointer(MOUSE_DRAGGED, 0, -1));
                mouse.reset();
                waitForTicks();
                assertEquals(down, history.scrollbar().offset());
            }
            return null;
        });
        Platform.runLater(test);
        test.get(10, TimeUnit.SECONDS);
    }

    private static String move(TerminalMouse mouse, int x, int y) {
        var event = TerminalMouseTest.pointer(javafx.scene.input.MouseEvent.MOUSE_MOVED, x, y);
        return new String(mouse.encode(event, false), java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test void redrawAndReattachWithoutLosingTerminalState() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var terminal = GhosttyTerminal.create(12, 3)) {
                terminal.setDefaultColors(0xffffff, 0x101010);
                terminal.write("\033[48;2;200;30;20m \033[0m\r\nA界e\u0301");
                var font = Font.font("Monospaced", 16);
                try (var view = new TerminalView(terminal, font)) {
                    var before = view.snapshot(null, null);
                    assertEquals(0xffc81e14, before.getPixelReader().getArgb(1, 1));
                    terminal.selection().start(0, 0, dk.xam.ghostty.vt.Selection.Unit.CELL);
                    view.refresh();
                    assertNotEquals(0xffc81e14, view.snapshot(null, null).getPixelReader().getArgb(1, 1));
                    terminal.selection().clear();
                    view.refresh();
                    assertEquals(0xffc81e14, view.snapshot(null, null).getPixelReader().getArgb(1, 1));
                    int w = (int) view.cellWidth(), h = (int) view.cellHeight();
                    boolean ink = false;
                    for (int x = 0; x < w; x++) for (int y = h; y < 2 * h; y++)
                        ink |= before.getPixelReader().getArgb(x, y) != 0xff101010;
                    assertTrue(ink, "expected painted text");
                    terminal.write("\033[?25l\033[2;1H\033[2K");
                    view.refresh();
                    var after = view.snapshot(null, null).getPixelReader();
                    assertEquals(0xffc81e14, after.getArgb(1, 1));
                    assertEquals(0xff101010, after.getArgb(w / 2, h + h / 2));
                    terminal.write("\033[?1003h\033[?1006h");
                    var mouse = view.mouse();
                    assertEquals("\033[<35;12;3M", move(mouse, 15 * w, 3 * h));
                    terminal.resize(16, 4);
                    view.refresh();
                    assertEquals(16 * w, view.snapshot(null, null).getWidth());
                    assertEquals("\033[<35;16;4M", move(mouse, 15 * w, 3 * h));
                    terminal.write("\033[?1016h");
                    assertEquals("\033[<35;5;6M", move(mouse, 5, 6));
                    assertEquals("\033[<35;6;6M", move(mouse, 6, 6));
                }
                assertFalse(terminal.isClosed());
                terminal.write("\033[H\033[48;2;12;34;56m ");
                try (var view = new TerminalView(terminal, font)) {
                    assertEquals(0xff0c2238, view.snapshot(null, null).getPixelReader().getArgb(1, 1));
                }
            }
            return null;
        });
        Platform.runLater(test);
        test.get(15, TimeUnit.SECONDS);
    }
}

package dk.xam.ghostty.pty;

import com.pty4j.PtyProcess;
import dk.xam.ghostty.terminal.TerminalSize;
import com.pty4j.unix.UnixPtyProcess;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.invoke.MethodHandle;
import java.util.Optional;

import static java.lang.foreign.ValueLayout.*;

/** Optional Unix calls missing from Pty4J. ConPTY and unsupported hosts use ordinary cell sizing. */
final class UnixPty {
    private static final long TIOCSWINSZ = switch (System.getProperty("os.name")) {
        case "Mac OS X" -> 0x80087467L;
        case "Linux" -> 0x5414L;
        default -> 0;
    };

    private static final long TIOCGWINSZ = switch (System.getProperty("os.name")) {
        case "Mac OS X" -> 0x40087468L;
        case "Linux" -> 0x5413L;
        default -> 0;
    };

    static Optional<TerminalSize> hostSize() {
        if (TIOCGWINSZ == 0 || !UnixPty.class.getModule().isNativeAccessEnabled()) return Optional.empty();
        try (var arena = Arena.ofConfined()) {
            var size = arena.allocate(8, 2);
            // Query stdout, not the input stream owned by the TUI event loop.
            if ((int) LibC.IOCTL.invokeExact(1, TIOCGWINSZ, size) != 0) return Optional.empty();
            return measuredSize(Short.toUnsignedInt(size.get(JAVA_SHORT, 2)), Short.toUnsignedInt(size.get(JAVA_SHORT, 0)),
                    Short.toUnsignedInt(size.get(JAVA_SHORT, 4)), Short.toUnsignedInt(size.get(JAVA_SHORT, 6)));
        } catch (Throwable failure) {
            if (failure instanceof Error error) throw error;
            return Optional.empty();
        }
    }

    static Optional<TerminalSize> measuredSize(int columns, int rows, int width, int height) {
        if (columns == 0 || rows == 0 || width < columns || height < rows) return Optional.empty();
        return Optional.of(new TerminalSize(columns, rows,
                Math.round((float) width / columns), Math.round((float) height / rows)));
    }

    private static int descriptor(PtyProcess process) {
        if (TIOCSWINSZ == 0 || !UnixPty.class.getModule().isNativeAccessEnabled()) return -1;
        return process instanceof UnixPtyProcess unix ? unix.getPty().getMasterFD() : -1;
    }

    private static class LibC {
        static final Linker LINKER = Linker.nativeLinker();
        static final MethodHandle IOCTL = LINKER.downcallHandle(LINKER.defaultLookup().findOrThrow("ioctl"),
                FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_LONG, ADDRESS), Linker.Option.firstVariadicArg(2));
        static final MethodHandle FOREGROUND = LINKER.downcallHandle(LINKER.defaultLookup().findOrThrow("tcgetpgrp"),
                FunctionDescriptor.of(JAVA_INT, JAVA_INT));
    }

    // Pty4J's WinSize drops ws_xpixel/ws_ypixel. Tools like icat query these directly.
    static boolean resize(PtyProcess process, int cols, int rows, int width, int height) {
        int fd = descriptor(process);
        if (fd < 0) return false;
        try (var arena = Arena.ofConfined()) {
            var size = arena.allocateFrom(JAVA_SHORT, (short) rows, (short) cols,
                    (short) Math.min(65535, width), (short) Math.min(65535, height));
            return (int) LibC.IOCTL.invokeExact(fd, TIOCSWINSZ, size) == 0;
        } catch (Throwable failure) {
            if (failure instanceof Error error) throw error;
            return false;
        }
    }

    static Optional<ProcessHandle> foreground(PtyProcess process) {
        int fd = descriptor(process);
        if (fd < 0) return Optional.empty();
        try {
            int pid = (int) LibC.FOREGROUND.invokeExact(fd);
            return pid > 0 ? ProcessHandle.of(pid) : Optional.empty();
        } catch (Throwable failure) {
            if (failure instanceof Error error) throw error;
            return Optional.empty();
        }
    }
}

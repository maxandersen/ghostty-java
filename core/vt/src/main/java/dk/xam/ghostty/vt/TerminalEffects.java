package dk.xam.ghostty.vt;

import dk.xam.ghostty.vt.ffm.generated.GhosttyTerminalBellFn;
import dk.xam.ghostty.vt.ffm.generated.GhosttyTerminalProgramStatusFn;
import dk.xam.ghostty.vt.ffm.generated.GhosttyTerminalProgressReportFn;
import dk.xam.ghostty.vt.ffm.generated.GhosttyTerminalSemanticPromptFn;
import dk.xam.ghostty.vt.ffm.generated.GhosttyTerminalPwdChangedFn;
import dk.xam.ghostty.vt.ffm.generated.GhosttyTerminalTitleChangedFn;
import dk.xam.ghostty.vt.ffm.generated.GhosttyTerminalWritePtyFn;

import java.lang.foreign.MemorySegment;
import java.util.function.Consumer;

import static dk.xam.ghostty.vt.ffm.generated.GhosttyVt.*;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;

/**
 * Typed registration for the libghostty-vt effect callbacks that this facade wraps. Each maps to
 * one {@code GHOSTTY_TERMINAL_OPT_*} callback in {@code terminal.h}:
 *
 * <table>
 *   <tr><th>Method</th><th>Native option</th><th>Fires when</th></tr>
 *   <tr><td>{@link #onWritePty}</td><td>WRITE_PTY</td><td>the terminal replies to a query (DA, DSR, DECRQM, ...)</td></tr>
 *   <tr><td>{@link #onBell}</td><td>BELL</td><td>BEL (0x07) is received</td></tr>
 *   <tr><td>{@link #onTitleChanged}</td><td>TITLE_CHANGED</td><td>OSC 0/2 changed the title; read {@link GhosttyTerminal#title()}</td></tr>
 *   <tr><td>{@link #onPwdChanged}</td><td>PWD_CHANGED</td><td>OSC 7 changed the working directory; read {@link GhosttyTerminal#pwd()}</td></tr>
 *   <tr><td>{@link #onProgramStatus}</td><td>PROGRAM_STATUS</td><td>OSC 7501 status report or reset</td></tr>
 *   <tr><td>{@link #onSemanticPrompt}</td><td>SEMANTIC_PROMPT</td><td>OSC 133 shell event</td></tr>
 *   <tr><td>{@link #onProgress}</td><td>PROGRESS_REPORT</td><td>OSC 9;4 progress report or reset</td></tr>
 * </table>
 *
 * <p>All callbacks run synchronously inside {@link GhosttyTerminal#write} on the writing thread.
 * Reading terminal state from a callback is allowed; mutating it (write/resize/reset/close) throws.
 * Exceptions are caught at the native boundary and rethrown from {@code write} as
 * {@link GhosttyCallbackException}. Passing {@code null} unregisters (restores the native default).
 *
 * <p>Other native callbacks (clipboard, enquiry, XTVERSION, color scheme, ...) are not
 * wrapped yet; register them with the raw bindings via {@link GhosttyTerminal#withNativeHandle},
 * keeping your upcall stubs alive until the terminal is closed.
 */
public final class TerminalEffects {
    private final GhosttyTerminal t;
    private volatile PtyWriter ptyWriter;
    private volatile Runnable bell, titleChanged, pwdChanged;
    private volatile Consumer<ProgramStatus> programStatus;
    private volatile Consumer<SemanticPrompt> semanticPrompt;
    private volatile Consumer<TerminalProgress> progress;
    private MemorySegment ptyStub, bellStub, titleStub, pwdStub, statusStub, promptStub, progressStub;

    TerminalEffects(GhosttyTerminal t) {
        this.t = t;
    }

    /** Where protocol replies go. Without one, queries get no reply (native default). */
    public TerminalEffects onWritePty(PtyWriter writer) {
        t.enter();
        try {
            this.ptyWriter = writer;
            if (writer != null && ptyStub == null) {
                ptyStub = GhosttyTerminalWritePtyFn.allocate((term, ud, data, len) -> dispatch("write_pty", () -> {
                    PtyWriter w = ptyWriter;
                    if (w != null) w.write(data.reinterpret(len).toArray(JAVA_BYTE));
                }), t.arena());
            }
            set(GHOSTTY_TERMINAL_OPT_WRITE_PTY(), writer == null ? MemorySegment.NULL : ptyStub, "WRITE_PTY");
            return this;
        } finally {
            t.exit();
        }
    }

    public TerminalEffects onBell(Runnable action) {
        t.enter();
        try {
            this.bell = action;
            if (action != null && bellStub == null) {
                bellStub = GhosttyTerminalBellFn.allocate((term, ud) -> run("bell", bell), t.arena());
            }
            set(GHOSTTY_TERMINAL_OPT_BELL(), action == null ? MemorySegment.NULL : bellStub, "BELL");
            return this;
        } finally {
            t.exit();
        }
    }

    public TerminalEffects onTitleChanged(Runnable action) {
        t.enter();
        try {
            this.titleChanged = action;
            if (action != null && titleStub == null) {
                titleStub = GhosttyTerminalTitleChangedFn.allocate((term, ud) -> run("title_changed", titleChanged), t.arena());
            }
            set(GHOSTTY_TERMINAL_OPT_TITLE_CHANGED(), action == null ? MemorySegment.NULL : titleStub, "TITLE_CHANGED");
            return this;
        } finally {
            t.exit();
        }
    }

    public TerminalEffects onPwdChanged(Runnable action) {
        t.enter();
        try {
            this.pwdChanged = action;
            if (action != null && pwdStub == null) {
                pwdStub = GhosttyTerminalPwdChangedFn.allocate((term, ud) -> run("pwd_changed", pwdChanged), t.arena());
            }
            set(GHOSTTY_TERMINAL_OPT_PWD_CHANGED(), action == null ? MemorySegment.NULL : pwdStub, "PWD_CHANGED");
            return this;
        } finally {
            t.exit();
        }
    }

    /**
     * Receive owned OSC 7501 reports. Registration also enables native support replies
     * via {@link #onWritePty}; leave unset when another emulator answers those queries.
     */
    public TerminalEffects onProgramStatus(Consumer<ProgramStatus> action) {
        t.enter();
        try {
            programStatus = action;
            if (action != null && statusStub == null) {
                statusStub = GhosttyTerminalProgramStatusFn.allocate((term, ud, report) ->
                        dispatch("program_status", () -> programStatus.accept(ProgramStatus.copy(report))), t.arena());
            }
            set(GHOSTTY_TERMINAL_OPT_PROGRAM_STATUS(), action == null ? MemorySegment.NULL : statusStub, "PROGRAM_STATUS");
            return this;
        } finally {
            t.exit();
        }
    }

    /** Receive owned OSC 133 prompt and command boundaries from shell integration. */
    public TerminalEffects onSemanticPrompt(Consumer<SemanticPrompt> action) {
        t.enter();
        try {
            semanticPrompt = action;
            if (action != null && promptStub == null) {
                promptStub = GhosttyTerminalSemanticPromptFn.allocate((term, ud, event) ->
                        dispatch("semantic_prompt", () -> semanticPrompt.accept(SemanticPrompt.copy(event))), t.arena());
            }
            set(GHOSTTY_TERMINAL_OPT_SEMANTIC_PROMPT(), action == null ? MemorySegment.NULL : promptStub, "SEMANTIC_PROMPT");
            return this;
        } finally {
            t.exit();
        }
    }

    /** Receive owned OSC 9;4 progress reports, including removal on full reset. */
    public TerminalEffects onProgress(Consumer<TerminalProgress> action) {
        t.enter();
        try {
            progress = action;
            if (action != null && progressStub == null) {
                progressStub = GhosttyTerminalProgressReportFn.allocate((term, ud, report) ->
                        dispatch("progress_report", () -> progress.accept(TerminalProgress.copy(report))), t.arena());
            }
            set(GHOSTTY_TERMINAL_OPT_PROGRESS_REPORT(), action == null ? MemorySegment.NULL : progressStub, "PROGRESS_REPORT");
            return this;
        } finally {
            t.exit();
        }
    }

    private void run(String name, Runnable r) {
        if (r != null) dispatch(name, r);
    }

    /** Runs Java code from an upcall: marks reentrancy, never lets a Throwable reach C. */
    private void dispatch(String name, Runnable r) {
        t.callbackDepth++;
        try {
            r.run();
        } catch (Throwable e) {
            t.recordCallbackFailure(name, e);
        } finally {
            t.callbackDepth--;
        }
    }

    private void set(int option, MemorySegment fn, String name) {
        // Callback options take the function pointer itself as the value.
        GhosttyException.check(ghostty_terminal_set(t.handle(), option, fn), "ghostty_terminal_set(" + name + ")");
    }
}

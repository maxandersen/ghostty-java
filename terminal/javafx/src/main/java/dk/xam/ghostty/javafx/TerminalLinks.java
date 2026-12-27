package dk.xam.ghostty.javafx;

import dk.xam.ghostty.terminal.TerminalLink;
import dk.xam.ghostty.vt.CellWidth;
import dk.xam.ghostty.vt.RenderState;
import javafx.scene.shape.LineTo;
import javafx.scene.shape.MoveTo;
import javafx.scene.shape.Path;
import java.util.ArrayList;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/** FX-thread hit testing. Viewport scanning is opt-in. */
public final class TerminalLinks {
    /** Convenience patterns, not an activation policy. Register only the ones you want. */
    public static final Pattern URL = Pattern.compile(
            "(?i)\\b(?:https?|file|ftp|ssh)://[^\\s<>\"'`]+(?<![.,;:!?)}\\]])");
    public static final Pattern PATH = Pattern.compile(
            "(?<![\\w./\\\\:])(?:[A-Za-z]:[\\\\/]|[.~]?/|\\.\\./|[\\w.-]++[\\\\/]|[\\w-]++\\.[\\w-]++(?=:\\d))"
            + "[^\\s<>\"'`]*(?<![.,;:!?)}\\]])");
    private record Rule(Pattern pattern, Function<MatchResult, String> target, Consumer<MatchResult> action) {}
    private final ArrayList<Rule> rules = new ArrayList<>();
    private final RenderState state;
    private final TerminalView view;
    private Path underline, revealed;
    private Runnable onRefresh;
    private Hit hovered;
    private Consumer<String> hyperlink;
    private Consumer<TerminalLink> onLink;
    private long frame;
    private int start, end;
    private Hit[] hits;
    private boolean[] explicit;
    private int[] offsets;
    private String line;

    TerminalLinks(TerminalView view, RenderState state) {
        this.view = view;
        this.state = state;
    }

    /** Underline the hit under the pointer without repainting the terminal canvas. */
    public Hit hoverAt(int column, int row) {
        var hit = at(column, row);
        if (hit == hovered) return hit;
        clearHover();
        if (hit == null) return null;
        if (underline == null) underline = overlay();
        draw(underline, hit);
        hovered = hit;
        return hit;
    }

    private Path overlay() {
        var path = new Path();
        path.setManaged(false);
        path.setMouseTransparent(true);
        path.setStroke(javafx.scene.paint.Color.DEEPSKYBLUE);
        path.setStrokeLineCap(javafx.scene.shape.StrokeLineCap.BUTT);
        view.addOverlay(path);
        return path;
    }

    private void draw(Path path, Hit hit) {
        for (int y = hit.startRow(); y <= hit.endRow(); y++) {
            double bottom = (y + 1) * view.cellHeight() - 0.5;
            int left = y == hit.startRow() ? hit.startColumn() : 0;
            int right = y == hit.endRow() ? hit.endColumn() + 1 : hit.columns;
            path.getElements().addAll(new MoveTo(left * view.cellWidth(), bottom),
                    new LineTo(right * view.cellWidth(), bottom));
        }
    }

    /** Called after a frame replaces the previous hits, including viewport-only scrolls. */
    public void setOnRefresh(Runnable action) { onRefresh = action; }

    void refreshed() {
        if (onRefresh != null) onRefresh.run();
    }

    /** Underline matches in this frame without resolving targets or invoking actions. */
    public void revealAll() {
        if (state.isClosed()) return;
        if (revealed == null) {
            revealed = overlay();
            revealed.getStyleClass().add("terminal-link-reveal");
            revealed.setOpacity(0.6);
        }
        revealed.getElements().clear();
        if (underline == null) underline = overlay();
        underline.setStrokeWidth(2);
        int cols = state.columns();
        int cells = cols * state.rows();
        for (int pos = 0; pos < cells;) {
            // Skip plain cells even in oversized wrapped runs where inference is disabled.
            boolean scanned = scan(pos / cols, cols);
            if (scanned && line != null) infer();
            int limit = scanned ? end : (pos / cols + 1) * cols;
            while (pos < limit) {
                Hit hit;
                if (scanned && !explicit[pos - start]) hit = hits[pos - start];
                else if (scanned || state.row(pos / cols).cell(pos % cols).hasHyperlink())
                    hit = explicitHit(pos % cols, pos / cols, cols);
                else hit = null;
                if (hit != null) {
                    draw(revealed, hit);
                    pos = hit.last;
                }
                pos++;
            }
        }
    }

    public void clearReveal() {
        if (revealed != null) revealed.getElements().clear();
        if (underline != null) underline.setStrokeWidth(1);
    }

    public void clearHover() {
        if (hovered != null) underline.getElements().clear();
        hovered = null;
    }

    /** Inclusive viewport coordinates. A hit stops working after refresh or matcher changes. */
    public final class Hit {
        private final long captured = frame;
        private final int first, last, columns;
        private final Supplier<String> target;
        private String resolved;
        private final Runnable action;
        private final TerminalLink link;

        private Hit(int first, int last, Supplier<String> target, Runnable action, TerminalLink link) {
            this.link = link;
            this.first = first;
            this.last = last;
            this.columns = state.columns();
            this.target = target;
            this.action = action;
        }

        public int startColumn() { return first % columns; }
        public int startRow() { return first / columns; }
        public int endColumn() { return last % columns; }
        public int endRow() { return last / columns; }
        public String target() {
            if (resolved == null) resolved = target.get();
            return resolved;
        }

        /** Invoke the registered host action, never a system opener. */
        public boolean activate() {
            return activate(0);
        }

        /** Supply TerminalInput modifier masks from the host's activation gesture. */
        public boolean activate(int modifiers) {
            if (captured != frame || state.isClosed()) return false;
            if (action != null) action.run();
            else {
                if (!target().equals(state.hyperlinkAt(startColumn(), startRow()).orElse(null))) return false;
                if (onLink != null) onLink.accept(link.withModifiers(modifiers));
                else hyperlink.accept(target());
            }
            return true;
        }
    }

    /** Explicit OSC 8 labels are never interpreted as inferred links, even without a handler. */
    public void setOnHyperlink(Consumer<String> action) {
        onLink = null;
        hyperlink = action;
        invalidate();
    }

    /** Replaces the target-only handler with an OSC 8 metadata callback. Null disables activation. */
    public void setOnLink(Consumer<TerminalLink> action) {
        hyperlink = null;
        onLink = action;
        invalidate();
    }

    /** First match wins. Use trusted, efficient patterns: matching runs on the calling thread. */
    public void addMatcher(Pattern pattern, Consumer<MatchResult> action) {
        addMatcher(pattern, MatchResult::group, action);
    }

    /** Resolve the destination lazily, only when the host asks for a hit's target. */
    public void addMatcher(Pattern pattern, Function<MatchResult, String> target, Consumer<MatchResult> action) {
        rules.add(new Rule(Objects.requireNonNull(pattern), Objects.requireNonNull(target), Objects.requireNonNull(action)));
        invalidate();
    }

    public void clearMatchers() {
        rules.clear();
        invalidate();
    }

    void invalidate() {
        clearHover();
        clearReveal();
        frame++;
        hits = null;
        explicit = null;
        line = null;
        offsets = null;
    }

    void close() {
        clearMatchers();
        hyperlink = null;
        onLink = null;
    }

    /** Returns null on misses. Cache one visible soft-wrapped line, including misses. */
    public Hit at(int column, int row) {
        if (state.isClosed() || (rules.isEmpty() && hyperlink == null && onLink == null)) return null;
        int cols = state.columns();
        if (column < 0 || column >= cols || row < 0 || row >= state.rows()) return null;
        int pos = row * cols + column;
        if (hits == null || pos < start || pos >= end) {
            if (!scan(row, cols)) return explicitHit(column, row, cols);
        }
        int index = pos - start;
        if (!explicit[index] && line != null) infer();
        if (explicit[index] && hits[index] == null) {
            var hit = explicitHit(column, row, cols);
            if (hit == null) return null;
            // A metadata callback needs the exact cell, not the first hovered cell in this span.
            if (onLink != null) hits[index] = hit;
            else {
                for (int i = Math.max(0, hit.first - start); i <= hit.last - start && i < hits.length; i++) {
                    if (explicit[i]) hits[i] = hit;
                }
            }
        }
        return hits[index];
    }

    private Hit explicitHit(int column, int row, int cols) {
        if (hyperlink == null && onLink == null) return null;
        var link = TerminalLink.at(state, column, row, 0);
        if (link == null) return null;
        return new Hit(link.startRow() * cols + link.startColumn(), link.endRow() * cols + link.endColumn(),
                link::target, null, link);
    }

    // Reject oversized wrapped runs rather than opening a truncated URL or path.
    private boolean scan(int row, int cols) {
        int top = row, bottom = row;
        while (top > 0 && state.row(top-1).wrapped()) {
            top--;
            if (row - top >= 7) return false;
        }
        while (bottom + 1 < state.rows() && state.row(bottom).wrapped()) {
            if (++bottom - top >= 7) return false;
        }
        boolean partial = (top == 0 && state.row(top).wrapContinuation())
                || (bottom == state.rows() - 1 && state.row(bottom).wrapped());
        int count = (bottom - top + 1) * cols;
        if (count > 4096) return false;
        start = top * cols;
        end = start + count;
        hits = new Hit[count];
        explicit = new boolean[count];
        var text = new StringBuilder(count);
        offsets = new int[count + 1];
        for (int y = top; y <= bottom; y++) {
            state.row(y).forEachCell(cell -> {
                int i = cell.row() * cols + cell.column() - start;
                offsets[i] = text.length();
                var width = cell.width();
                if (width == CellWidth.SPACER_TAIL) {
                    if (i > 0) {
                        offsets[i] = offsets[i-1];
                        explicit[i] = explicit[i-1];
                    }
                } else if (width != CellWidth.SPACER_HEAD) {
                    explicit[i] = cell.hasHyperlink();
                    if (text.length() <= 8192) text.append(cell.hasText() ? cell.text() : " ");
                }
            });
        }
        offsets[count] = text.length();
        line = partial || text.length() > 8192 || rules.isEmpty() ? null : text.toString();
        return true;
    }

    private void infer() {
        int count = hits.length;
        for (var rule : rules) {
            var matcher = rule.pattern.matcher(line);
            int i = 0;
            while (matcher.find()) {
                if (matcher.start() == matcher.end()) continue;
                while (i < count && offsets[i] < matcher.start()) i++;
                int from = i;
                boolean free = true;
                while (i < count && offsets[i] < matcher.end()) {
                    if (explicit[i] || hits[i] != null) free = false;
                    i++;
                }
                if (!free || from == i || offsets[from] != matcher.start() || offsets[i] != matcher.end()) continue;
                var match = matcher.toMatchResult();
                var hit = new Hit(start + from, start + i - 1, () -> rule.target.apply(match), () -> rule.action.accept(match), null);
                java.util.Arrays.fill(hits, from, i, hit);
            }
        }
        line = null;
        offsets = null;
    }
}

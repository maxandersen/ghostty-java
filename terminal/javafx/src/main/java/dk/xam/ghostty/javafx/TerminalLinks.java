package dk.xam.ghostty.javafx;

import dk.xam.ghostty.terminal.LinkIndex;
import dk.xam.ghostty.vt.RenderState;
import javafx.scene.shape.LineTo;
import javafx.scene.shape.MoveTo;
import javafx.scene.shape.Path;

/** JavaFX overlays for the shared viewport link index. */
public final class TerminalLinks extends LinkIndex {
    private final TerminalView view;
    private Path underline, revealed;
    private Runnable onRefresh;
    private Hit hovered;

    TerminalLinks(TerminalView view, RenderState state) {
        super(state);
        this.view = view;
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
            int left = hit.firstColumn(y);
            int right = hit.lastColumn(y) + 1;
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
        if (revealed == null) {
            revealed = overlay();
            revealed.getStyleClass().add("terminal-link-reveal");
            revealed.setOpacity(0.6);
        }
        revealed.getElements().clear();
        if (underline == null) underline = overlay();
        underline.setStrokeWidth(2);
        for (var hit : visible()) draw(revealed, hit);
    }

    public void clearReveal() {
        if (revealed != null) revealed.getElements().clear();
        if (underline != null) underline.setStrokeWidth(1);
    }

    public void clearHover() {
        if (hovered != null) underline.getElements().clear();
        hovered = null;
    }

    @Override public void invalidate() {
        clearHover();
        clearReveal();
        super.invalidate();
    }
}

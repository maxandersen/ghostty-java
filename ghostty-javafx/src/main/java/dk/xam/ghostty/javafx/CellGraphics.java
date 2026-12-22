package dk.xam.ghostty.javafx;

import javafx.scene.canvas.GraphicsContext;
import javafx.scene.shape.StrokeLineCap;

/** Grid primitives whose edges must meet even if the font has side bearings. */
final class CellGraphics {
    private static final int LEFT = 1, RIGHT = 2, UP = 4, DOWN = 8;

    static boolean draw(GraphicsContext g, char c, double x, double y, double w, double h, double thickness) {
        if (c == '\uE0B0' || c == '\uE0B2') {
            boolean right = c == '\uE0B0';
            double base = right ? x : x + w;
            g.beginPath();
            g.moveTo(base, y);
            g.lineTo(right ? x + w : x, y + h / 2);
            g.lineTo(base, y + h);
            g.closePath();
            g.fill();
            return true;
        }

        int edges = switch (c) {
            case '─', '━' -> LEFT | RIGHT;
            case '│', '┃' -> UP | DOWN;
            case '┌', '┏', '╭' -> RIGHT | DOWN;
            case '┐', '┓', '╮' -> LEFT | DOWN;
            case '└', '┗', '╰' -> RIGHT | UP;
            case '┘', '┛', '╯' -> LEFT | UP;
            case '├', '┣' -> UP | DOWN | RIGHT;
            case '┤', '┫' -> UP | DOWN | LEFT;
            case '┬', '┳' -> LEFT | RIGHT | DOWN;
            case '┴', '┻' -> LEFT | RIGHT | UP;
            case '┼', '╋' -> LEFT | RIGHT | UP | DOWN;
            default -> 0;
        };
        if (edges == 0) return false;
        if ("━┃┏┓┗┛┣┫┳┻╋".indexOf(c) >= 0) thickness *= 2;
        thickness = Math.min(thickness, Math.min(w, h));
        double cx = x + Math.floor((w - thickness + 1) / 2), cy = y + Math.floor((h - thickness + 1) / 2);
        if (c >= '╭' && c <= '╰') {
            g.setStroke(g.getFill());
            g.setLineWidth(thickness);
            g.setLineCap(StrokeLineCap.BUTT);
            cx += thickness / 2;
            cy += thickness / 2;
            double end = (edges & DOWN) != 0 ? y + h : y;
            g.beginPath();
            g.moveTo((edges & RIGHT) != 0 ? x + w : x, cy);
            g.quadraticCurveTo(cx, cy, cx, (cy + end) / 2);
            g.lineTo(cx, end);
            g.stroke();
            return true;
        }
        if ((edges & (LEFT | RIGHT)) != 0) {
            double from = (edges & LEFT) != 0 ? x : cx;
            double to = (edges & RIGHT) != 0 ? x + w : cx + thickness;
            g.fillRect(from, cy, to - from, thickness);
        }
        if ((edges & (UP | DOWN)) != 0) {
            double from = (edges & UP) != 0 ? y : cy;
            double to = (edges & DOWN) != 0 ? y + h : cy + thickness;
            g.fillRect(cx, from, thickness, to - from);
        }
        return true;
    }
}

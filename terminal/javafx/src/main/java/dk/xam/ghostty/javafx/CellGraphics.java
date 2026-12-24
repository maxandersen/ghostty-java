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

        if (c >= '▀' && c <= '▟') {
            block(g, c, x, y, w, h);
            return true;
        }

        int edges = switch (c) {
            case '─', '━', '═' -> LEFT | RIGHT;
            case '│', '┃', '║' -> UP | DOWN;
            case '┌', '┏', '╭', '╔' -> RIGHT | DOWN;
            case '┐', '┓', '╮', '╗' -> LEFT | DOWN;
            case '└', '┗', '╰', '╚' -> RIGHT | UP;
            case '┘', '┛', '╯', '╝' -> LEFT | UP;
            case '├', '┣', '╠' -> UP | DOWN | RIGHT;
            case '┤', '┫', '╣' -> UP | DOWN | LEFT;
            case '┬', '┳', '╦' -> LEFT | RIGHT | DOWN;
            case '┴', '┻', '╩' -> LEFT | RIGHT | UP;
            case '┼', '╋', '╬' -> LEFT | RIGHT | UP | DOWN;
            default -> 0;
        };
        if (edges == 0) return false;
        if ("━┃┏┓┗┛┣┫┳┻╋".indexOf(c) >= 0) thickness *= 2;
        thickness = Math.min(thickness, Math.min(w, h));
        double cx = x + Math.floor((w - thickness + 1) / 2), cy = y + Math.floor((h - thickness + 1) / 2);
        if (c >= '═' && c <= '╬' && Math.min(w, h) >= 3 * thickness) {
            doubleRules(g, edges, x, y, w, h, cx, cy, thickness);
            return true;
        }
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

    private static void doubleRules(GraphicsContext g, int edges, double x, double y,
                                    double w, double h, double cx, double cy, double t) {
        // At each perpendicular branch the nearer rail turns; the far rail continues.
        for (int side = -1; side <= 1; side += 2) {
            double lineY = cy + side * t, lineX = cx + side * t;
            boolean turnY = (edges & (side < 0 ? UP : DOWN)) != 0;
            boolean turnX = (edges & (side < 0 ? LEFT : RIGHT)) != 0;
            if (!turnY && (edges & (LEFT | RIGHT)) == (LEFT | RIGHT)) {
                g.fillRect(x, lineY, w, t);
            } else {
                double start = turnY ? cx + t : cx - t;
                if ((edges & LEFT) != 0) g.fillRect(x, lineY, cx - x + (turnY ? 0 : 2*t), t);
                if ((edges & RIGHT) != 0) g.fillRect(start, lineY, x + w - start, t);
            }
            if (!turnX && (edges & (UP | DOWN)) == (UP | DOWN)) {
                g.fillRect(lineX, y, t, h);
            } else {
                double start = turnX ? cy + t : cy - t;
                if ((edges & UP) != 0) g.fillRect(lineX, y, t, cy - y + (turnX ? 0 : 2*t));
                if ((edges & DOWN) != 0) g.fillRect(lineX, start, t, y + h - start);
            }
        }
    }

    private static void block(GraphicsContext g, char c, double x, double y, double w, double h) {
        if (c >= '▁' && c <= '█') {
            double fill = Math.max(1, Math.round(h * (c - '▀') / 8));
            g.fillRect(x, y + h - fill, w, fill);
        } else if (c >= '▉' && c <= '▏') {
            g.fillRect(x, y, Math.max(1, Math.round(w * ('▐' - c) / 8)), h);
        } else if (c >= '░' && c <= '▓') {
            double alpha = g.getGlobalAlpha();
            g.setGlobalAlpha(alpha * (c - '▐') / 4);
            g.fillRect(x, y, w, h);
            g.setGlobalAlpha(alpha);
        } else if (c == '▀' || c == '▔') {
            g.fillRect(x, y, w, Math.max(1, Math.floor(h / (c == '▀' ? 2 : 8))));
        } else if (c == '▐' || c == '▕') {
            double fill = Math.max(1, Math.floor(w / (c == '▐' ? 2 : 8)));
            g.fillRect(x + w - fill, y, fill, h);
        } else {
            // Bits in reading order: top left, top right, bottom left, bottom right.
            int mask = switch (c) {
                case '▖' -> 4; case '▗' -> 8; case '▘' -> 1; case '▙' -> 13; case '▚' -> 9;
                case '▛' -> 7; case '▜' -> 11; case '▝' -> 2; case '▞' -> 6; case '▟' -> 14;
                default -> throw new AssertionError(c);
            };
            double left = Math.round(w / 2), top = Math.floor(h / 2);
            if ((mask & 1) != 0) g.fillRect(x, y, left, top);
            if ((mask & 2) != 0) g.fillRect(x + left, y, w - left, top);
            if ((mask & 4) != 0) g.fillRect(x, y + top, left, h - top);
            if ((mask & 8) != 0) g.fillRect(x + left, y + top, w - left, h - top);
        }
    }
}

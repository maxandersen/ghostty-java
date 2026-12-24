package dk.xam.ghostty.vt;

/** Visits cells with a reused, borrowed {@link CellView}. Do not retain the view. */
@FunctionalInterface
public interface CellVisitor {
    void visit(CellView cell);
}

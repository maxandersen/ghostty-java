package io.github.maxandersen.ghosttyvt;

import java.util.Arrays;

/**
 * What changed since the render state was last {@linkplain RenderState#clean() cleaned}.
 *
 * <p>Maps directly to {@code GhosttyRenderStateDirty}. For {@code PARTIAL}, the row list comes from
 * libghostty-vt's own per-row dirty flags ({@code ghostty_render_state_row_iterator_next_dirty});
 * nothing is inferred by diffing.
 */
public sealed interface RenderDamage {

    /** Nothing changed; rendering can be skipped. */
    record None() implements RenderDamage {}

    /** Global state changed (resize, palette, screen switch, ...): redraw everything. */
    record Full() implements RenderDamage {}

    /** Only these viewport rows (ascending) need redrawing. */
    record Rows(int[] indices) implements RenderDamage {
        public Rows {
            indices = indices.clone();
        }

        @Override
        public int[] indices() {
            return indices.clone();
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Rows r && Arrays.equals(indices, r.indices);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(indices);
        }

        @Override
        public String toString() {
            return "Rows" + Arrays.toString(indices);
        }
    }

    RenderDamage NONE = new None();
    RenderDamage FULL = new Full();
}

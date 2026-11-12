package io.github.maxandersen.ghosttyvt;

/**
 * Opaque row identity across render-state updates ({@code GhosttyRenderStateRowId}).
 * Only equality is meaningful. Use it to reuse cached per-row rendering when a row scrolls.
 */
public record RowId(long bits0, long bits1) {}

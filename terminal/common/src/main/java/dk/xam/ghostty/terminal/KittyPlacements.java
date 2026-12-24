package dk.xam.ghostty.terminal;

import dk.xam.ghostty.vt.ImagePlacement;
import dk.xam.ghostty.vt.RenderState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static dk.xam.ghostty.vt.ImagePlacement.ImageLayer.ABOVE_TEXT;
import static dk.xam.ghostty.vt.ImagePlacement.KittyPlacementKind.FIXED;
import static dk.xam.ghostty.vt.ImagePlacement.KittyPlacementKind.VIRTUAL;

/** Kitty images drawn over a terminal's text grid. */
public final class KittyPlacements {
    private KittyPlacements() {}

    /** Virtual runs and above-text fixed placements in ascending z order, preserving ties. */
    public static List<ImagePlacement> overlay(RenderState state) {
        var placements = new ArrayList<ImagePlacement>();
        state.forEachImage(p -> {
            if (p.isKitty() && (p.kittyKind() == VIRTUAL || (p.kittyKind() == FIXED && p.layer() == ABOVE_TEXT)))
                placements.add(p);
        });
        placements.sort(Comparator.comparingInt(ImagePlacement::z));
        return placements;
    }
}

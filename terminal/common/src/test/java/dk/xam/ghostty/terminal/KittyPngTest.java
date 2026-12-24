package dk.xam.ghostty.terminal;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNull;

class KittyPngTest {
    @Test void kittyPngRejectsOversizedHeaderBeforeReadingPixels() throws Exception {
        // Valid 8192 x 8192 IHDR followed by only two pixels.
        assertNull(KittyPng.decode(java.util.Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAIAAAACAACAYAAAByqspZAAAAEUlEQVR4nGP4z8Dwn1tMsQEADiwCwfgI+K0AAAAASUVORK5CYII=")));
    }
}

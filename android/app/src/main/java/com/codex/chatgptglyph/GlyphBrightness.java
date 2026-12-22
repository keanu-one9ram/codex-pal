package com.codex.chatgptglyph;

/** Existing artwork uses 8-bit greyscale; the Toy SDK expects 11-bit LED levels. */
final class GlyphBrightness {
    static final int TOY_PEAK = 2047;
    static int[] forToy(int[] artwork) {
        int[] output = new int[artwork.length];
        for (int i = 0; i < artwork.length; i++) {
            int level = Math.max(0, Math.min(255, artwork[i]));
            output[i] = (level * TOY_PEAK + 127) / 255;
        }
        return output;
    }
}

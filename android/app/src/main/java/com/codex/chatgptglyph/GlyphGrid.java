package com.codex.chatgptglyph;

/** Physical widths of the centred LED rows, shared by artwork and screen previews. */
final class GlyphGrid {
    private static final int[] LARGE = {
            7,11,15,17,19,21,21,23,23,25,25,25,25,25,25,25,23,23,21,21,19,17,15,11,7
    };
    private static final int[] SMALL = {5,9,11,11,13,13,13,13,13,11,11,9,5};

    static int width(int size, int row) {
        return size == 13 ? SMALL[row] : LARGE[row];
    }
}

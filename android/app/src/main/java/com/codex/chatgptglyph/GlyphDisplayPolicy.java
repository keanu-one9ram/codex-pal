package com.codex.chatgptglyph;

/** Pure policy shared by Toy and automatic app rendering. */
final class GlyphDisplayPolicy {
    enum Route { OFF, TOY, APP }

    static Route route(boolean enabled, boolean toySelected, boolean alwaysRespond,
                       boolean hasActiveState) {
        if (!enabled) return Route.OFF;
        if (toySelected) return Route.TOY;
        return alwaysRespond && hasActiveState ? Route.APP : Route.OFF;
    }
}

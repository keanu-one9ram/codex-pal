package com.codex.chatgptglyph;

/** Static, code-native dot-matrix quota graphics. Unknown is distinct from zero. */
final class QuotaFrames {
    private static final long DAY_MS = 86_400_000L;
    private static final String[] DIGITS = {
            "111101101101111", "010110010010111", "111001111100111",
            "111001111001111", "101101111001001", "111100111001111",
            "111100111101111", "111001010010010", "111101111101111",
            "111101111001111"
    };

    static int[] render(int size, QuotaProvider.Snapshot snapshot, long now) {
        int[] pixels = new int[size * size];
        int index = displayedWindow(snapshot, now);
        String percent = index < 0 ? "--" : snapshot.remaining(index, now) + "%";
        if (size == 13) {
            smallPercent(pixels, percent);
            smallText(pixels, resetLabel(snapshot, now), 7);
        } else {
            text(pixels, size, percent, 5);
            text(pixels, size, resetLabel(snapshot, now), 15);
        }
        return pixels;
    }

    // The percentage and countdown belong to the same cycle. For multi-cycle accounts choose the
    // shortest available cycle; the app still lists every returned cycle.
    static int displayedWindow(QuotaProvider.Snapshot snapshot, long now) {
        for (int i = 0; i < snapshot.windows.size(); i++) {
            if (snapshot.remaining(i, now) != null) return i;
        }
        return -1;
    }

    static String resetLabel(QuotaProvider.Snapshot snapshot, long now) {
        int index = displayedWindow(snapshot, now);
        if (index < 0) return "--D";
        Long reset = snapshot.windows.get(index).resetsAtSeconds;
        if (reset == null || reset <= 0 || reset > Long.MAX_VALUE / 1000) return "--D";
        long remaining = reset * 1000L - now;
        if (remaining <= 0) return "--D";
        long days = remaining / DAY_MS;
        return days == 0 ? "<1D" : days > 99 ? "99+" : days + "D";
    }

    /** Redraw only at a day-label boundary, quota expiry, or quota reset. No network. */
    static long nextUpdateAtMillis(QuotaProvider.Snapshot snapshot, long now) {
        int index = displayedWindow(snapshot, now);
        if (index < 0) return 0;
        long next = snapshot.expiresAtMillis(now);
        Long reset = snapshot.windows.get(index).resetsAtSeconds;
        if (reset != null && reset > now / 1000 && reset <= Long.MAX_VALUE / 1000) {
            long resetMillis = reset * 1000L;
            long days = (resetMillis - now) / DAY_MS;
            if (days > 0 && days <= 100) next = Math.min(next, resetMillis - days * DAY_MS + 1);
        }
        return next > now ? next : 0;
    }

    static String tokenLabel(Long tokens, boolean tiny) {
        if (tokens == null || tokens < 0) return "--";
        if (tokens < 1000) return tokens.toString();
        long unit = 1000;
        String suffix = "K";
        if (tokens >= 1_000_000_000L) { unit = 1_000_000_000L; suffix = "B"; }
        else if (tokens >= 1_000_000L) { unit = 1_000_000L; suffix = "M"; }
        long whole = tokens / unit;
        if (whole >= 1000) return ">99B";
        if (!tiny && whole < 10) return String.format(java.util.Locale.US, "%.1f%s",
                Math.floor(tokens / (double) unit * 10) / 10, suffix);
        return whole + suffix;
    }

    private static void smallPercent(int[] pixels, String label) {
        if (label.equals("100%")) {
            // Compact 11-pixel form fits the 13x13 circular boundary.
            stamp(pixels, 13, "1111", 1, 4, 1, 2);
            stamp(pixels, 13, "111101101111", 3, 4, 3, 2);
            stamp(pixels, 13, "111101101111", 3, 4, 6, 2);
            stamp(pixels, 13, "10010001", 2, 4, 10, 2);
        } else smallText(pixels, label, 2);
    }

    private static void smallText(int[] pixels, String label, int top) {
        int left = (13 - (label.length() * 4 - 1)) / 2;
        for (int i = 0; i < label.length(); i++) {
            String shape = glyph(label.charAt(i));
            String compact = shape.substring(0, 9) + shape.substring(12, 15);
            stamp(pixels, 13, compact, 3, 4, left + i * 4, top);
        }
    }

    private static void text(int[] data, int size, String text, int top) {
        int width = -1;
        for (int i = 0; i < text.length(); i++) width += text.charAt(i) == ' ' ? 2 : 4;
        int left = (size - width) / 2;
        int offset = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            stamp(data, size, glyph(c), 3, 5, left + offset, top);
            offset += c == ' ' ? 2 : 4;
        }
    }

    private static String glyph(char c) {
        return c >= '0' && c <= '9' ? DIGITS[c - '0']
                : c == '%' ? "101001010100101"
                : c == 'D' ? "110101101101110"
                : c == 'K' ? "101101110101101"
                : c == 'M' ? "101111111101101"
                : c == 'B' ? "110101110101110"
                : c == '.' ? "000000000000010"
                : c == '<' ? "001010100010001"
                : c == '>' ? "100010001010100"
                : c == '+' ? "000010111010000"
                : c == '-' ? "000000111000000" : "000000000000000";
    }

    private static void stamp(int[] data, int size, String glyph, int width, int height, int left, int top) {
        for (int p = 0; p < width * height; p++) {
            if (glyph.charAt(p) == '1') set(data, size, left + p % width, top + p / width, 255);
        }
    }

    private static void set(int[] data, int size, int x, int y, int brightness) {
        if (x >= 0 && y >= 0 && x < size && y < size) data[y * size + x] = brightness;
    }
}

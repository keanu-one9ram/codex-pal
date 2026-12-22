package com.codex.chatgptglyph;

/** Three banks of mist share a moving surface, with different depths and drift. */
final class VoiceCloudFrames {
    private static final int PERIOD = 12_000 / VoiceFaceFrames.FRAME_MS;

    private VoiceCloudFrames() {}

    private static double smooth(double t) {
        t = Math.min(1, Math.max(0, t));
        return t * t * (3 - 2 * t);
    }

    static int[] render(int size, long tick, double speech) {
        int[] pixels = new int[size * size];
        double t = (tick % PERIOD) * (Math.PI * 2 / PERIOD);
        double swell = .069 + speech * .083;
        double drift = .29 * Math.sin(t) + .07 * Math.sin(2 * t - .8);
        double surge = speech * .085 * Math.sin(4 * t + .8);
        double lift = .04 * Math.cos(2 * t) + speech * (.038 + .033 * Math.sin(5 * t));

        for (int i = 0; i < size; i++) {
            double x = (i + .5) / size;
            double u = x + drift + surge;
            double slope = Math.sin(5.3 * u - t + 1.3);
            double far = .58 - lift + swell * (.82 * slope + .32 * Math.sin(11 * u + 2 * t));
            double middle = .64 - lift + swell * (.89 * Math.sin(6.2 * u + .8)
                    + .26 * Math.cos(12.5 * u + 3 * t));
            double near = .78 - lift + swell * (.68 * Math.cos(5.9 * x + 2 * t - surge * 5)
                    + .37 * Math.sin(8.4 * u - 3 * t));
            for (int j = 0; j < size; j++) {
                if (Math.abs(i - size / 2) > GlyphGrid.width(size, j) / 2) continue;
                double y = (j + .5) / size;
                // Curl the edges of the mist around migrating pockets of clearer sky.
                double curl = Math.sin(13 * u + 7 * y + 2 * t + 1.8 * Math.sin(10 * y - t + 3 * x));
                double wisp = Math.cos(24 * u - 18 * y - 3 * t + curl);
                double v = y + (.036 + speech * .020) * curl + .017 * wisp;
                double light = .48 * smooth((v - far + .185) / .245);
                light += (1 - light) * smooth((v - middle + .125) / .16);
                double shadow = smooth((y + .05 * curl - near + .06) / .14);
                light *= 1 - .83 * shadow;
                light += (.72 - light) * smooth((v - near - .018) / .164);
                pixels[j * size + i] = (int) (light * 255 + .5);
            }
        }
        return pixels;
    }

    // The Android preview can show blue sky. Only cloud density reaches the monochrome LEDs.
    static int previewColor(int level, int row, int size) {
        double sky = smooth(row / (size - 1.0));
        double cloud = level / 255.0;
        int red = (int) (255 - (228 - sky * 96) * (1 - cloud));
        int green = (int) (255 - (146 - sky * 90) * (1 - cloud));
        int blue = (int) (255 - 7 * (1 - sky) * (1 - cloud));
        return 0xff000000 | (red << 16) | (green << 8) | blue;
    }
}

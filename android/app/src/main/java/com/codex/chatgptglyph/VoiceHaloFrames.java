package com.codex.chatgptglyph;

/** ChatGPT's dark blue wave on a light background. */
final class VoiceHaloFrames {
    static final int PERIOD = 10_000 / VoiceFaceFrames.FRAME_MS;
    private static final int DARK = 13, LIGHT = 250;
    private static final double TAU = 2 * Math.PI;

    private VoiceHaloFrames() {}

    private static double bell(double v) { return Math.exp(-v * v); }
    private static double phase(long tick) { return Math.floorMod(tick, PERIOD) * TAU / PERIOD; }
    private static double clamp(double v) { return Math.max(0, Math.min(1, v)); }
    private static double smooth(double v) { v = clamp(v); return v * v * (3 - 2*v); }

    static int[] render(int n, long tick, double speech) {
        int[] pixels = new int[n*n];
        double t = phase(tick);
        double breath = .5 + .5 * Math.sin(2*t - .5*Math.cos(t));
        // Short, uneven peaks with softer landings, reserved for detected speech.
        double bounce = speech * (.44 * Math.sin(12*t + 1.2*Math.sin(3*t))
                + .31 * Math.sin(17*t + .74) + .25 * Math.sin(7*t - .56));
        for (int x = 0; x < n; x++) {
            double u = (x + .5) / n;
            double slow = TAU * (.88*u - .11) - 2*t - .35*Math.sin(t);
            double fast = TAU * (1.22*u + .2) - 5*t - .55*Math.sin(3*t);
            double front = Math.cos(fast);
            double flick = Math.sin(TAU * 1.87*u - 9*t + .85*Math.sin(2*t));
            double lift = speech * (.074 + .081*front + .031*flick) + .095*bounce;
            double swell = Math.cos(slow);
            double y0 = .81 - .039*breath - .054*swell - .011*Math.cos(2*slow + .4) - lift;
            double strength = .76 + .15*swell + .046*Math.sin(1.5*slow + .52)
                    + .12*speech + .11*speech*front;
            double width = .217 + .027*swell + .023*speech*flick;
            for (int y = 0; y < n; y++) {
                if (Math.abs(x - n/2) > GlyphGrid.width(n,y)/2) continue;
                double v = (y + .5) / n;
                double band = bell((v - y0) / width);
                double base = smooth((v - .19) / .76);
                double undertow = bell((v - y0 - .195 + .04*Math.sin(slow - .6)) / .117);
                double deep = .43*base + .77*strength*band*smooth((v - .23) / .36)
                        - (.082 + .071*Math.sin(slow) + .054*speech*flick)*undertow;
                pixels[y*n + x] = (int) Math.round(LIGHT - (LIGHT - DARK)*clamp(deep));
            }
        }
        return pixels;
    }

    // LED level sets the base colour. Speech accents follow the band.
    static int previewColor(int level, int x, int y, int n, long tick, double speech) {
        double d = clamp((LIGHT-level)/(double)(LIGHT-DARK));
        double u = (x+.5) / n, v = (y+.5) / n;
        double t = phase(tick);
        double blue = smooth((d - .05)/.94);
        double cyan = smooth((v - .71)/.27) * (.55 - .45*Math.cos(TAU*u - 2*t));
        double a = TAU*(1.22*u + .2) - 5*t - .55*Math.sin(3*t);
        double pigment = speech * bell((v - .61 + .05*Math.sin(a))/.154) * smooth(d/.52);
        double violet = pigment * (.5 + .5*Math.cos(a + .97));
        double mint = pigment * (.5 + .5*Math.cos(a - .97));
        double coral = pigment * Math.pow(.5 + .5*Math.sin(a + .2), 4);
        double gold = pigment * Math.pow(.5 + .5*Math.sin(a - .45), 7);
        int r = channel(249 - 89*d - 100*blue - 24*cyan + 92*violet - 30*mint + 52*coral + 63*gold);
        int g = channel(249 - 56*d - 59*blue + 35*cyan - 36*violet + 46*mint - 22*coral + 25*gold);
        int b = channel(250 - 20*d + 15*cyan + 12*violet - 26*mint - 29*coral - 68*gold);
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }

    private static int channel(double v) { return (int) Math.round(255 * clamp(v/255)); }
}

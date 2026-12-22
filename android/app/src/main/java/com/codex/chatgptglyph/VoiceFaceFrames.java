package com.codex.chatgptglyph;

/** Stateless face artwork. The same session, time and turn produce the same LEDs in both views. */
final class VoiceFaceFrames {
    static final int FRAME_MS = 40;
    private static final int WINDOW = 230;
    private static final int CURIOUS = 0, WINK = 1, BORED = 2, GLANCE = 3, DELIGHT = 4;
    private final int size;
    private final int[] pixels;
    private final boolean small;
    private final int mid;

    private VoiceFaceFrames(int size) {
        this.size = size;
        small = size == 13;
        mid = size / 2;
        pixels = new int[size * size];
    }

    static int[] render(int size, long tick, long seed, long speechTick) {
        VoiceFaceFrames face = new VoiceFaceFrames(size);
        face.draw(Math.max(0, tick), seed, speechTick);
        return face.pixels;
    }

    static int untilNextFrame(long elapsedMs) {
        return FRAME_MS - Math.floorMod(elapsedMs, FRAME_MS);
    }

    // Hash time windows independently. A dropped frame never advances a random generator.
    private static long mix(long value) {
        long x = value + 0x9e3779b97f4a7c15L;
        x = (x ^ (x >>> 30)) * 0xbf58476d1ce4e5b9L;
        x = (x ^ (x >>> 27)) * 0x94d049bb133111ebL;
        return x ^ (x >>> 31);
    }

    private static double ease(double t) {
        t = Math.min(1, Math.max(0, t));
        return t * t * (3 - 2 * t);
    }

    private static double blink(int frame) {
        return switch (frame) {
            case 0 -> .46;
            case 1, 2 -> 1;
            case 3 -> .58;
            case 4 -> .16;
            default -> 0;
        };
    }

    private static int mood(long seed, long window) {
        // Choose even windows freely. Odd ones exclude both neighbors, even after a time jump.
        int choice = (int) ((mix(seed ^ window) >>> 24) % 5);
        if ((window & 1) != 0) {
            int before = mood(seed, window - 1), after = mood(seed, window + 1);
            while (choice == before || choice == after) choice = (choice + 1) % 5;
        }
        return choice;
    }

    private void draw(long tick, long seed, long speechTick) {
        long window = tick / WINDOW;
        int local = (int) (tick % WINDOW);
        long bits = mix(seed ^ window);
        int mood = mood(seed, window);
        int side = (bits & 1) == 0 ? -1 : 1;
        int blinkAt = 29 + (int) ((bits >>> 1) % 48);
        double blink = blink(local - blinkAt);
        if ((bits & 14) == 2) blink = Math.max(blink, blink(local - blinkAt - 9));

        // A quick look, then a hold, then a softer return. Most of the time the face rests.
        int at = local - 96 - (int) ((bits >>> 11) % 66);
        int hold = switch (mood) {
            case WINK -> 21;
            case BORED -> 49;
            case GLANCE -> 25;
            default -> 33;
        } + (int) ((bits >>> 17) % 13);
        double amount = ease(at / 5.0) * ease((hold - at) / 7.0);
        double glance = switch (mood) {
            case GLANCE -> small ? 1 : 2;
            case BORED -> small ? .66 : 1.3;
            case CURIOUS -> small ? .32 : .65;
            default -> 0;
        } * side * amount;
        for (int sign = -1; sign <= 1; sign += 2) {
            boolean far = sign != side;
            double x = mid + sign * (small ? 3 : 5.5) + glance;
            double y = (small ? 4.55 : 9) + (mood == GLANCE ? -.55 * amount : 0);
            double halfW = small ? 1.22 : 2.12;
            double halfH = small ? 1.92 : 3.5;
            double lid = blink;
            double arc = 0;
            if (amount > 0) switch (mood) {
                case CURIOUS -> {
                    if (far) lid = .35 * amount;
                    else {
                        y -= (small ? .42 : .65) * amount;
                        halfH += (small ? .12 : .35) * amount;
                        brow(x, side, amount);
                    }
                }
                case WINK -> {
                    if (!far) {
                        lid = ease((at - 1) / 2.0) * ease((hold - 7 - at) / 3.0);
                        arc = lid * .73;
                    }
                }
                case BORED -> {
                    lid = .77 * amount;
                    y += (small ? .32 : .65) * amount;
                }
                case DELIGHT -> {
                    arc = amount;
                    lid = amount;
                }
            }
            eye(x, y, halfW, halfH, lid, arc);
        }
        double smile = 1;
        if (mood == BORED || mood == CURIOUS) smile -= amount * (mood == BORED ? 1 : .75);
        if (mood == DELIGHT) smile += .45 * amount;
        double smirk = mood == WINK ? side * amount : 0;
        mouth(mid + glance * .52, smile, smirk, speechTick, mix(seed + tick - speechTick));
    }

    private void eye(double x, double y, double w, double h, double lid, double arc) {
        w += (small ? .40 : .70) * lid;
        h += ((small ? .57 : .95) - h) * lid;
        y += (small ? .35 : .55) * lid;
        double radius = Math.min(w, h);
        for (int i = (int)(x - w); i <= x + w + 1; i++) {
            double dx = Math.abs(i - x);
            double curve = arc * (small ? 1.1 : 1.95) * (dx * dx / (w * w) - .38);
            double center = y + curve;
            for (int j = (int)(center - h); j <= center + h + 1; j++) {
                double a = Math.max(0, dx - w + radius);
                double b = Math.max(0, Math.abs(j - center) - h + radius);
                light(i, j, radius + .5 - Math.sqrt(a * a + b * b));
            }
        }
    }

    private void brow(double x, int side, double amount) {
        double span = small ? 1.45 : 2.6;
        for (int i = (int)(x - span); i <= x + span + 1; i++) {
            double u = (i - x) / span;
            double y = (small ? 1.5 : 3.2) - amount * (small ? .65 : 1.05)
                    + (.45 * u * u + .39 * side * u) * (small ? .7 : 1);
            double edge = Math.min(1, span + .5 - Math.abs(i - x));
            for (int j = (int)y - 1; j <= y + 2; j++)
                light(i, j, amount * edge * Math.max(0, (small ? 1 : 1.25) - Math.abs(j - y)));
        }
    }

    // Each digit is one LED, from dark (.) to full brightness (f). Only the outer
    // edges taper. The height of the solid silhouette conveys how far the jaw opens.
    private static final String CLOSED =
            "......." + "......." + "3.....3" + "9e767e9" + "4fffff4" + "..262.." + ".......";
    private static final String[] SMILE = {
            CLOSED,
            "......." + "......." + "7dcccd7" + "9fffff9" + ".cfffc." + "..494.." + ".......",
            "......." + ".43334." + "9fffff9" + "cfffffc" + "4fffff4" + ".9fff9." + "..bfb..",
            ".26762." + "8fffff8" + "efffffe" + "9fffff9" + ".efffe." + ".4fff4." + "...5..."
    };
    private static final String[] ROUND = {
            CLOSED,
            "......." + "..484.." + ".9fff9." + ".fffff." + ".8fff8." + "..383.." + ".......",
            "..3b3.." + ".afffa." + ".efffe." + ".fffff." + ".efffe." + ".afffa." + "..3b3..",
            ".3bfb3." + "3fffff3" + "efffffe" + "fffffff" + "efffffe" + "3fffff3" + ".3bfb3."
    };
    private static final String SMALL_CLOSED = "4...4" + "8fff8" + "..2..";
    private static final String[] SMALL_SMILE = {
            SMALL_CLOSED,
            "27772" + "afffa" + "2bfb2",
            "6fef6" + "bfffb" + ".cfc.",
            "6fff6" + "dfffd" + "3dfd3"
    };
    private static final String[] SMALL_ROUND = {
            SMALL_CLOSED,
            ".5b5." + ".fff." + ".5b5.",
            ".afa." + ".fff." + ".afa.",
            "2afa2" + "8fff8" + "2afa2"
    };

    private void mouth(double x, double smile, double smirk, long speechTick, long seed) {
        if (speechTick < 0) {
            restingMouth(x, smile, smirk);
            return;
        }
        // Vary syllable spacing, jaw depth and rounding. A short rest separates phrases.
        long pair = mix(seed + speechTick / 81);
        int split = 30 + (int)((pair >>> 7) % 22);
        int local = (int) (speechTick % 81);
        boolean second = local >= split;
        if (second) local -= split;
        long phrase = second ? mix(pair) : pair;
        int duration = (second ? 81 - split : split) - 1 - (int) ((phrase >>> 4) % 6);
        int beats = Math.max(3, (duration + 4) / 8 + (int)(phrase & 1));
        double opening = 0;
        boolean round = false;
        if (local < duration) {
            double position = (local + .55) * beats / duration;
            int syllable = (int) position;
            long shape = mix(phrase + syllable);
            double t = position - syllable;
            double peak = .38 + .11 * ((shape >>> 5) & 3) / 3;
            double pulse = ease((Math.min(t / peak, (1 - t) / (1 - peak)) - .08) * 1.18);
            opening = pulse * (.55 + .45 * ((shape >>> 11) & 15) / 15);
            round = (shape & 7) < 3;
        }
        // Both sets share a closed pose so switching contours never snaps the corners.
        String[] poses = small ? (round ? SMALL_ROUND : SMALL_SMILE) : (round ? ROUND : SMILE);
        speakingMouth((int) Math.round(x), poses, opening);
    }

    private void speakingMouth(int x, String[] poses, double opening) {
        double phase = opening * (poses.length - 1);
        int k = Math.min((int)phase, poses.length - 2);
        double blend = phase - k;
        int width = small ? 5 : 7;
        int top = small ? 8 : 14;
        for (int i = 0; i < poses[k].length(); i++) {
            int a = Math.max(0, Character.digit(poses[k].charAt(i), 16));
            int b = Math.max(0, Character.digit(poses[k + 1].charAt(i), 16));
            light(x - width / 2 + i % width, top + i / width, (a + (b - a) * blend) / 15);
        }
    }

    private void restingMouth(double x, double smile, double smirk) {
        double half = (small ? 2.85 : 5.1) * (.80 + .20 * smile);
        double base = small ? 9.05 : 17.55;
        double lip = small ? .55 : .91;
        for (int i = (int)(x - half - lip); i <= x + half + lip + 1; i++) {
            double u = Math.min(1, Math.max(-1, (i - x) / half));
            double corner = (smile + smirk * u * .68) * u * u;
            double y = base - (small ? .95 : 1.65) * corner;
            double dx = Math.max(0, Math.abs(i - x) - half);
            for (int j = (int)(y - lip); j <= y + lip + 1; j++) {
                double dy = Math.abs(j - y);
                light(i, j, lip + .5 - Math.sqrt(dx * dx + dy * dy));
            }
        }
    }

    private void light(int x, int y, double coverage) {
        if (coverage < .09 || y < 0 || y >= size) return;
        int left = (size - GlyphGrid.width(size, y)) / 2;
        if (x < left || x >= size - left) return;
        pixels[y * size + x] = Math.max(pixels[y * size + x], Math.min(255, (int)(coverage * 255 + .5)));
    }
}

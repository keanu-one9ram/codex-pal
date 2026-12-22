package com.codex.chatgptglyph;

/** Single-writer envelope for a Gemini Halo display. Only the last shown frame is retained.
 * A null stage denotes the non-Halo screen (quota, task, or another voice style).
 * A null target ends the display. No timer or SDK work is owned by this class. */
final class GeminiFade {
    static final int OUT_MS = 160, IN_MS = 200;
    static final class Frame {
        final int[] raw;
        final GeminiStage stage;
        final double opacity;

        Frame(int[] raw, GeminiStage stage) { this(raw, stage, 1); }

        private Frame(int[] raw, GeminiStage stage, double opacity) {
            this.raw = raw;
            this.stage = stage;
            this.opacity = opacity;
        }

        Frame at(double level) {
            return opacity == level ? this : new Frame(raw,stage,level);
        }

        int[] leds() {
            if (opacity == 1) return raw;
            // Never mutate the original array: task animations may reuse it.
            int[] scaled = new int[raw.length];
            for (int i=0; i<raw.length; i++) scaled[i] = (int)Math.round(raw[i]*opacity);
            return scaled;
        }

        int color(int x, int y, int n) {
            int v = raw[n*y+x];
            int rgb = stage == null ? (v==0?49:60+v*195/255)*0x010101
                    : GeminiStageFrames.previewColor(v);
            // Fade the colour after mapping brightness.
            int r = blend(rgb>>16 & 255), g = blend(rgb>>8 & 255), b = blend(rgb & 255);
            return 0xff000000 | (r<<16) | (g<<8) | b;
        }

        private int blend(int value) { return (int)Math.round(24+(value-24)*opacity); }
    }

    private final GeminiStageFrames orb = new GeminiStageFrames();
    private enum Phase { STEADY, GATHER, OUT, IN }
    private Phase phase = Phase.STEADY;
    private long start;
    private double from;
    private Frame shown;

    boolean moving() { return phase != Phase.STEADY; }
    boolean hasHalo() { return shown != null && shown.stage != null; }

    void reset() {
        orb.reset();
        shown = null;
        phase = Phase.STEADY;
    }

    private static double smooth(double t) {
        t = Math.max(0, Math.min(1, t));
        return t*t*(3-2*t);
    }

    private void begin(Phase next, long now, double level) {
        phase = next;
        start = now;
        from = level;
    }

    Frame nextHalo(GeminiStage stage, int n, long now) {
        return nextHalo(stage, n, now, stage == GeminiStage.IDLE);
    }

    Frame nextHalo(GeminiStage.Pose pose, int n, long now) {
        return nextHalo(pose.stage, n, now, pose.quietEnd);
    }

    private Frame nextHalo(GeminiStage stage, int n, long now, boolean quietEnd) {
        if (shown != null && shown.raw.length != n*n) reset();
        return next(new Frame(orb.next(n,stage,now,quietEnd),stage),now);
    }

    Frame next(Frame target, long now) {
        if (target != null && shown != null && target.raw.length != shown.raw.length) reset();
        if (shown == null) {
            if (target == null || target.stage == null) return shown = target;
            begin(Phase.IN, now, 0);
        } else {
            // Only crossing the session boundary uses a fade. The orb morphs in place.
            boolean same = target != null && (target.stage == null) == (shown.stage == null);
            boolean leaving = phase == Phase.GATHER || phase == Phase.OUT;
            if (leaving && same) begin(Phase.IN, now, shown.opacity);
            if (!same && !leaving) {
                boolean gather = hasHalo() && shown.opacity > 0 && orb.gather(now);
                begin(gather ? Phase.GATHER : Phase.OUT, now, shown.opacity);
            }
        }
        if (phase == Phase.GATHER) {
            long end = start + GeminiStageFrames.GATHER_MS;
            int n = (int)Math.sqrt(shown.raw.length);
            int[] closing = orb.next(n, GeminiStage.IDLE, Math.min(now,end));
            shown = new Frame(closing, GeminiStage.IDLE, from);
            if (now < end) return shown;
            begin(Phase.OUT, end, from);
        }
        if (phase == Phase.OUT) {
            long elapsed = now - start;
            if (elapsed < OUT_MS && from > 0)
                return shown = shown.at(from*(1-smooth(elapsed/(double)OUT_MS)));
            if (target == null) {
                reset();
                return null;
            }
            // Only the most recent request survives. Never queue intermediate patterns.
            begin(Phase.IN, now, 0);
        }
        if (target.stage == null) orb.reset();
        if (phase == Phase.IN) {
            long elapsed = now - start;
            if (elapsed < IN_MS)
                return shown = target.at(from+(1-from)*smooth(elapsed/(double)IN_MS));
            phase = Phase.STEADY;
        }
        return shown = target;
    }
}

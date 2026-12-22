package com.codex.chatgptglyph;

import static com.codex.chatgptglyph.GeminiStage.*;

/** One continuous contour per display. Time is monotonic and independent of callback frequency. */
final class GeminiStageFrames {
    static final int MORPH_MS = 400;
    static final int QUIET_RETURN_MS = 800;
    static final int GATHER_MS = 240;
    static final int DRIFT_MS = 12_000;
    static final int BREATH_MS = 2_400;
    private static final double TAU = 2 * Math.PI;

    private GeminiStage target;
    private long start;
    private Shape source, last;
    private int duration;

    void reset() { target = null; last = null; }

    // A panel can disappear during a reply without ever reporting silence.
    // Collapse from the exact frame on screen, with no unobserved beat in between.
    boolean gather(long now) {
        if (last == null || last.reply < .35) return false;
        source = last;
        start = now;
        duration = GATHER_MS;
        target = IDLE;
        return true;
    }

    /** Static examples and reduced motion. Live displays use next() to retain both phases. */
    static int[] render(int n, GeminiStage stage, long tick) {
        return new Shape(stage).advance(stage, tick * (double)VoiceFaceFrames.FRAME_MS, MORPH_MS).draw(n);
    }

    int[] next(int n, GeminiStage stage, long now) {
        // Scripted previews use an idle handoff to demonstrate a normal ending.
        return next(n, stage, now, stage == IDLE);
    }

    int[] next(int n, GeminiStage stage, long now, boolean quietEnd) {
        if (target == null) {
            source = new Shape(stage);
            start = now;
            duration = MORPH_MS;
            target = stage;
        }
        last = source.advance(target, Math.max(0, now - start), duration);
        if (stage != target) {
            // A quick change starts at the current geometry, even halfway through an inversion.
            source = last;
            start = now;
            duration = target == ANSWERING && stage == IDLE && quietEnd
                    ? QUIET_RETURN_MS : MORPH_MS;
            target = stage;
        }
        return last.draw(n);
    }

    // App palette only. Keep the colour transfer identical for all four stages.
    static int previewColor(int level) {
        double p = level / 255.0;
        int r = 27 + (int)(222*p*p);
        int g = 32 + (int)(220*p);
        int b = 47 + (int)(208*Math.sqrt(p));
        return 0xff000000 | r << 16 | g << 8 | b;
    }

    private static final class Shape {
        final double edge, breath, active, reply, inverse, speechMs, seam;

        Shape(GeminiStage stage) {
            this(0, 0, stage == THINKING || stage == ANSWERING ? 1 : 0,
                    stage == ANSWERING ? 1 : 0, stage == LISTENING ? 1 : 0, 0, stage == ANSWERING ? 1 : 0);
        }

        Shape(double edge, double breath, double active, double reply, double inverse, double speechMs, double seam) {
            this.edge = edge;
            this.breath = breath;
            this.active = active;
            this.reply = reply;
            this.inverse = inverse;
            this.speechMs = speechMs;
            this.seam = seam;
        }

        Shape advance(GeminiStage stage, double ms, double duration) {
            double u = Math.min(1, ms / duration);
            // Integrate smoothstep analytically so drift stays frame-rate independent.
            double ease = u*u*(3 - 2*u);
            double easedMs = ms < duration ? duration*u*u*u*(1 - .5*u) : ms - .5*duration;
            // The cut is already fully open at .66–.70. On quiet release,
            // traverse this invisible part in two frames, then let the bridge
            // grow before the contour expands. Keep its exact depth on retarget.
            double cut = seam;
            if (duration == QUIET_RETURN_MS)
                cut -= Math.max(0, cut-.66)*Math.min(1, ms/(2*VoiceFaceFrames.FRAME_MS));
            cut += ((stage == ANSWERING ? 1 : 0)-cut)*ease;
            double da = (stage == THINKING || stage == ANSWERING ? 1 : 0) - active;
            double dr = (stage == ANSWERING ? 1 : 0) - reply;
            double di = (stage == LISTENING ? 1 : 0) - inverse;
            double activeMs = active*ms + da*easedMs;
            double replyMs = reply*ms + dr*easedMs;
            // Hold the last syllable while closing. Resume it on reversal rather
            // than starting another attack underneath a partly closed seam.
            double clock = stage == ANSWERING ? speechMs + ms : u == 1 ? 0 : speechMs;
            return new Shape(edge + TAU*(ms + 4*activeMs - 2*replyMs)/DRIFT_MS,
                    breath + TAU*(activeMs - .4*replyMs)/BREATH_MS,
                    active + da*ease, reply + dr*ease, inverse + di*ease, clock, cut);
        }

        int[] draw(int n) {
            int[] frame = new int[n*n];
            // The same contour continues moving behind the opening seams. Settle
            // the breathing amplitude as the segments take over the motion.
            double radius = n*(.28*(1-active) + .267*active - .108*(active-reply)*Math.cos(breath));
            Segments segments = reply > 0 ? new Segments(n, speechMs/1000) : null;
            if (reply == 1) {
                segments.draw(frame);
                return frame;
            }
            double drift = edge + .18*Math.sin(2*edge);
            double cx = n*.024*Math.sin(2*edge + .65);
            double cy = n*.020*Math.cos(3*edge - .32);
            int mid = n / 2;
            for (int y = -mid; y <= mid; y++) {
                int half = GlyphGrid.width(n,y+mid)/2;
                for (int x = -half; x <= half; x++) {
                    double dx = x - cx, dy = y - cy;
                    double r = Math.sqrt(dx*dx + dy*dy);
                    double angle = Math.atan2(dy, dx);
                    double contour = 1 + .127*Math.cos(2*angle - 3*drift)
                            + .090*Math.sin(3*angle + 2*edge + .7)
                            + .035*Math.cos(4*angle - 5*edge + .4);
                    double boundary = radius * contour;
                    double depth = Math.min(1, r / boundary);
                    double distance = boundary - r;
                    if (segments != null) distance = segments.morph(x, y, distance, reply, seam);
                    double coverage = clamp(.5 + distance*.88/(1-reply));
                    int fill = (int)Math.round((255 - 45*depth*depth*(1-reply))*coverage);
                    double level = invert(fill, distance/n);
                    frame[(y+mid)*n + x+mid] = (int)Math.round(Math.max(0, Math.min(255, level)));
                }
            }
            return frame;
        }

        private static double clamp(double value) {
            return Math.max(0, Math.min(1, value));
        }

        private double invert(int level, double distance) {
            if (inverse == 0) return level;
            if (inverse == 1) return 255-level;
            // A straight crossfade would become a flat grey disc at 50%. Carry the
            // contour through the reversal with a soft moving ridge around its edge.
            double v = distance / .072;
            double ridge = 106*Math.exp(-v*v) - 35;
            return level + (255-2*level)*inverse + ridge*4*inverse*(1-inverse);
        }
    }

    /** A single set of column endpoints drives both the split and the
     * settled LEDs. Beats are visual pacing, not a waveform from the microphone. */
    private static final class Segments {
        private static final double[][] BEATS = {
                {.34,.90}, {.62,.63}, {.94,1}, {1.21,.52}, {1.42,.69}, {1.98,.94},
                {2.28,.56}, {2.51,.77}, {2.92,.94}, {3.13,.44}, {3.77,.80}, {4.03,1}, {4.39,.64},
                {4.88,.86}, {5.12,.57}, {5.46,.70}, {5.73,.98}, {6.35,.76}, {6.60,.54},
                {6.94,.90}, {7.48,.72}, {7.77,.95}, {8.08,.58}, {8.35,.77}, {8.60,.46},
                {9.05,.92}, {9.29,.66}, {9.71,.87}, {10.01,.51}, {10.25,.75}, {10.54,.92},
                {11.15,.63}, {11.46,.82}, {11.73,.99}, {12.03,.60}, {12.48,.72}, {12.72,.88}
        };

        // On the large grid keep even the strongest beat inside the central
        // 10 x 11 LEDs. Each two-column stroke is followed by a two-column gap.
        private static final int SPACING = 4;
        private static final int PEAK = 5;
        private final int size, halfWidth;
        private final double[] top, bottom;

        Segments(int n, double seconds) {
            size = n;
            halfWidth = n == 25 ? SPACING : 4;
            top = new double[2*halfWidth + 1];
            bottom = new double[top.length];
            double centre = beat(seconds);
            if (n == 25) {
                // Keep a fixed horizontal axis. The middle speaks first, then
                // the two sides answer at different points in the syllable.
                double middle = 1 + (PEAK-1)*centre;
                double left = .24 + 3*(.8*beat(seconds-.048) + .2*centre);
                double right = .24 + 3*(.8*beat(seconds-.104) + .2*centre);
                for (int x=-halfWidth; x<=halfWidth; x++) {
                    // The gaps are part of the contour until it has contracted.
                    double side = x<0 ? left : right;
                    double radius = middle + (side-middle)*Math.abs(x)/halfWidth;
                    top[x+halfWidth] = bottom[x+halfWidth] = radius;
                }
                return;
            }

            // Keep the original, wider 13 x 13 artwork.
            for (int k=-1; k<=1; k++) {
                int side = Math.abs(k);
                double delayed = k==0 ? centre : beat(seconds - .058*side - .019*k);
                double base = side==0 ? 2.55 : 1.04;
                double lift = side==0 ? 2.85 : 2.1;
                double reach = base + lift*(.63*delayed + .37*centre) + .36*Math.sin(3*seconds+.7*k);
                double shift = .50*Math.sin(3.5*seconds+1.05*k+.3);
                for (int x=4*k-1; x<=4*k+1; x++) {
                    if (Math.abs(x)>halfWidth) continue;
                    double round = Math.abs(x)==1 ? 1 : 0;
                    if (Math.abs(x)==4) round = Shape.clamp(reach-1);
                    double extent = Math.max(Math.abs(shift),reach-round);
                    top[x+halfWidth] = extent + shift;
                    bottom[x+halfWidth] = extent - shift;
                }
            }
            for (int i=2; i<top.length; i+=4) {
                top[i] = (top[i-1]+top[i+1])*.5;
                bottom[i] = (bottom[i-1]+bottom[i+1])*.5;
            }
        }

        private static double beat(double seconds) {
            double t = seconds % 13.2;
            double level = 0;
            for (double[] pulse : BEATS) {
                double dt = t-pulse[0];
                if (dt < -.35) break;
                if (dt > .50) continue;
                double z = dt / (dt < 0 ? .075 : .106);
                level += pulse[1]*Math.exp(-.5*z*z);
            }
            return Math.min(1,level);
        }

        // Duplicate the three anchors at -4, 0 and 4 one column to the left.
        // The half-pixel offset stays fixed through the split and rejoin.
        private int sourceX(int x) {
            if (size != 25) return x;
            if (x <= -SPACING-1 || x == -1 || x == SPACING-1) return x+1;
            return x;
        }

        private boolean gap(int ax) {
            return size == 25 ? ax > 0 && ax < halfWidth : ax == 2;
        }

        // Shrink the large orb before cutting the two channels from their
        // ends. On release the same geometry reconnects before it expands.
        double morph(int x, int y, double orb, double open, double cut) {
            x = sourceX(x);
            int ax = Math.abs(x);
            int i = Math.max(0, Math.min(top.length-1,x+halfWidth));
            double span = Math.min(top[i]+y,bottom[i]-y)+.5;
            double segment = Math.min(span,halfWidth+.5-ax);
            double contract = size == 25 ? open*(2-open) : open;
            double d = orb + (segment-orb)*contract;
            if (gap(ax)) {
                // Start outside the full orb, even at the peak of a thinking pulse.
                double split = size == 25 ? Shape.clamp(cut/.70) : Shape.clamp((cut-.04)/.62);
                double bridge = (size*.5+1)*(1-split)-.75;
                d = Math.min(d,bridge-Math.abs(y));
            }
            return d;
        }

        void draw(int[] frame) {
            int mid = size/2;
            int first = size==25 ? -halfWidth-1 : -halfWidth;
            for (int x=first; x<=halfWidth; x++) {
                int source = sourceX(x);
                if (gap(Math.abs(source))) continue;
                int i = source+halfWidth;
                for (int y=-(int)Math.round(top[i]); y<=(int)Math.round(bottom[i]); y++) {
                    if (Math.abs(x)<=GlyphGrid.width(size,y+mid)/2)
                        frame[(y+mid)*size+x+mid] = 255;
                }
            }
        }
    }
}

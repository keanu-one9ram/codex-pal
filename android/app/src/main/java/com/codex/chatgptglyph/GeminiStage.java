package com.codex.chatgptglyph;

/** The assistant panel by itself is idle. Only the local preview follows a script. */
enum GeminiStage {
    IDLE, LISTENING, THINKING, ANSWERING;

    enum Signal { QUIET, INPUT, OUTPUT, AMBIGUOUS, UNAVAILABLE }

    static boolean eligible(VoiceOrigin origin, VoiceStyle style, boolean follow,
                            boolean rendering, GlyphDisplayPolicy.Route route) {
        return origin.gemini && style == VoiceStyle.HALO && follow && rendering
                && route != GlyphDisplayPolicy.Route.OFF;
    }

    static Signal classify(int recognition, int otherInputs, int assistants, int otherPlayers) {
        if (otherPlayers != 0 || assistants > 1 || recognition > 1 || otherInputs > 0)
            return Signal.AMBIGUOUS;
        // Some assistant sessions keep the input open during a reply.
        if (assistants == 1) return Signal.OUTPUT;
        return recognition == 1 ? Signal.INPUT : Signal.QUIET;
    }

    /** Calls are confined to the render queue. UI readers only see the published pose. */
    static final class Tracker {
        private static final int THINK_LIMIT_MS = 12_000;
        private long candidateSince;
        private Signal candidate = Signal.UNAVAILABLE;
        private volatile Pose pose = new Pose(IDLE, 0);

        Pose pose() { return pose; }

        void reset(long now) {
            candidate = Signal.UNAVAILABLE;
            candidateSince = now;
            pose = new Pose(IDLE, now);
        }

        void accept(Signal signal, long now) {
            if (candidate != signal) {
                candidate = signal;
                candidateSince = now;
            }
            long elapsed = now - candidateSince;
            if (signal == Signal.AMBIGUOUS || signal == Signal.UNAVAILABLE) {
                move(IDLE, now);
            } else if (signal == Signal.INPUT) {
                if (elapsed >= 100) move(LISTENING, now);
            } else if (signal == Signal.OUTPUT) {
                if (elapsed >= 140) move(ANSWERING, now);
            } else if (pose.stage == LISTENING && elapsed >= 240) {
                // A gap after real recognition is evidence of a possible request, not proof.
                move(THINKING, now);
            } else if (pose.stage == THINKING && now - pose.since >= THINK_LIMIT_MS) {
                move(IDLE, now);
            } else if (pose.stage == ANSWERING && signal == Signal.QUIET && elapsed >= 320) {
                // Loss of audio configuration also goes idle, but only stable
                // silence gets the longer return. An input handoff stays fast.
                pose = new Pose(IDLE, now, true);
            }
        }

        private void move(GeminiStage next, long now) {
            if (pose.stage != next) pose = new Pose(next, now);
        }
    }

    static final class Pose {
        final GeminiStage stage;
        final long since;
        final boolean quietEnd;

        Pose(GeminiStage value, long startMs) { this(value, startMs, false); }

        private Pose(GeminiStage value, long startMs, boolean quietEnd) {
            stage = value;
            since = startMs;
            this.quietEnd = quietEnd;
        }
    }

    // Settings preview only. Use the same renderer, without registering an audio observer.
    static Pose demo(long tick) {
        long t = Math.floorMod(tick, 250);
        long start = tick - t;
        GeminiStage stage = IDLE;
        if (t >= 165) { stage = ANSWERING; start += 165; }
        else if (t >= 105) { stage = THINKING; start += 105; }
        else if (t >= 45) { stage = LISTENING; start += 45; }
        return new Pose(stage, start * VoiceFaceFrames.FRAME_MS);
    }
}

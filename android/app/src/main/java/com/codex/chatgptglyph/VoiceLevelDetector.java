package com.codex.chatgptglyph;

import static com.codex.chatgptglyph.VoiceTempo.State.*;

/** One Voice session/output route. Inputs are elapsedRealtime and Visualizer RMS in mB. */
final class VoiceLevelDetector {
    private static final int ATTACK_MS = 100, RELEASE_MS = 300, MAX_GAP_MS = 250;
    private static final int FLAT_TIMEOUT_MS = 3_000;
    private static final int DIGITAL_FLOOR = -9_600, MIN_OPEN = -8_200, MAX_OPEN = -3_400;
    private static final int ABOVE_NOISE = 1_000, BELOW_SPEECH = 2_200, HYSTERESIS = 500;
    private static final int START_VARIATION = 200, FLAT_TOLERANCE = 50;

    private VoiceTempo.State state;
    private long lastMs, pendingMs, flatSince;
    private int previous, flatReference, floor, speech, low, high, count;

    VoiceLevelDetector() { reset(); }

    void reset() {
        state = UNKNOWN;
        lastMs = pendingMs = -1;
        floor = DIGITAL_FLOOR;
        speech = DIGITAL_FLOOR;
        previous = Integer.MIN_VALUE;
    }

    int thresholdMb() {
        if (lastMs < 0) return Integer.MIN_VALUE;
        int open = Math.max(floor + ABOVE_NOISE, speech - BELOW_SPEECH);
        return Math.max(MIN_OPEN, Math.min(MAX_OPEN, open)) - (state == SPEAKING ? HYSTERESIS : 0);
    }

    VoiceTempo.State sample(long nowMs, int rmsMb) {
        // Some mixers report slightly below -96 dBFS, or above full scale.
        if (nowMs < 0 || rmsMb < -12_000 || rmsMb > 1_200) {
            reset();
            return UNKNOWN;
        }
        if (nowMs == lastMs) return state;
        if (nowMs < lastMs || lastMs >= 0 && nowMs - lastMs > MAX_GAP_MS) reset();
        lastMs = nowMs;
        int value = Math.max(rmsMb, DIGITAL_FLOOR);
        int threshold = thresholdMb();
        if (previous == Integer.MIN_VALUE || Math.abs(value - flatReference) > FLAT_TOLERANCE) {
            flatReference = value;
            flatSince = nowMs;
        }

        if (state == SPEAKING) {
            if (value < threshold) {
                if (pendingMs < 0) pendingMs = nowMs;
                if (nowMs - pendingMs >= RELEASE_MS) {
                    state = SILENT;
                    pendingMs = -1;
                    floor = value;
                    speech = DIGITAL_FLOOR;
                }
            } else if (nowMs - flatSince >= FLAT_TIMEOUT_MS) {
                // A frozen positive reading should not keep the mouth moving indefinitely.
                reset();
                return UNKNOWN;
            } else {
                pendingMs = -1;
                // Two adjacent levels keep an isolated loud spike out of the speech reference.
                speech = Math.max(speech, Math.min(previous, value));
            }
        } else if (value < threshold) {
            pendingMs = -1;
            // Follow a quieter baseline immediately, but learn rising background noise slowly.
            floor = value < floor ? value : floor + (value - floor) / 8;
        } else if (nowMs - flatSince >= RELEASE_MS) {
            // Attaching to an already stationary high reading must not let a single
            // later spike pass the attack test using the plateau's elapsed time.
            pendingMs = -1;
            floor = value;
        } else {
            if (pendingMs < 0) {
                pendingMs = nowMs;
                count = 0;
                // A transition out of quiet is evidence even for a constant test tone.
                low = previous == Integer.MIN_VALUE ? value : previous;
                high = value;
            }
            low = Math.min(low, value);
            high = Math.max(high, value);
            count++;
            // Until an actual transition is seen, a constant reading (including the
            // Visualizer silence sentinel) cannot establish a working audio path.
            if (count >= 3 && nowMs - pendingMs >= ATTACK_MS && high - low >= START_VARIATION) {
                state = SPEAKING;
                pendingMs = -1;
                speech = Math.min(previous, value);
            }
        }
        previous = value;
        return state;
    }
}

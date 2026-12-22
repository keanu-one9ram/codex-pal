package com.codex.chatgptglyph;

import java.util.Arrays;
import java.util.concurrent.ThreadLocalRandom;

/** All styles share a session clock. Changing the artwork never resets a turn or flight. */
final class VoiceTempo {
    enum State {
        UNKNOWN(1), SPEAKING(1.5), SILENT(.30);

        private final double[] edges;
        State(double flightSpeed) { edges = VoiceBallFrames.timeline(flightSpeed); }
    }

    private State state = State.UNKNOWN;
    private long startMs, changedMs, seed;
    private double phaseAtChange, lastTick, glowAtChange, lastGlow;

    synchronized void reset(long nowMs) {
        state = State.UNKNOWN;
        startMs = changedMs = nowMs;
        phaseAtChange = lastTick = glowAtChange = lastGlow = 0;
        seed = ThreadLocalRandom.current().nextLong();
    }

    synchronized void setState(State next, long nowMs) {
        if (next == state || nowMs < changedMs) return;
        // Keep the already sampled pose until the next 40 ms tick, while applying
        // the new velocity at the exact event time, even for sub-frame changes.
        lastTick = frameAt(nowMs);
        phaseAtChange = phase(nowMs);
        lastGlow = speechEnvelope(startMs + tick(nowMs) * VoiceFaceFrames.FRAME_MS);
        glowAtChange = speechEnvelope(nowMs);
        changedMs = nowMs;
        state = next;
    }

    // Keep the ripples moving through quick speech pauses, even if another style is visible.
    private double speechEnvelope(long nowMs) {
        if (nowMs < changedMs) return lastGlow;
        boolean speaking = state == State.SPEAKING;
        double t = Math.max(0, Math.min(1, (nowMs - changedMs) / (speaking ? 320.0 : 880.0)));
        return glowAtChange + ((speaking ? 1 : 0) - glowAtChange) * t * t * (3 - 2 * t);
    }

    synchronized double frameAt(long nowMs) {
        long elapsed = Math.max(0, nowMs - startMs);
        long tick = nowMs - elapsed % VoiceBallFrames.FRAME_MS;
        return tick < changedMs ? lastTick : phase(tick);
    }

    private double phase(long atMs) {
        if (atMs == changedMs) return phaseAtChange;
        double elapsed = (atMs - changedMs) / (double) VoiceBallFrames.FRAME_MS;
        if (state == State.UNKNOWN) return (phaseAtChange + elapsed) % VoiceBallFrames.FRAME_COUNT;
        double[] normal = State.UNKNOWN.edges, current = state.edges;
        double time = convert(phaseAtChange, normal, current) + elapsed;
        return convert(time % current[current.length - 1], current, normal);
    }

    // Map the fraction of the current flight or compression to another timeline.
    private static double convert(double t, double[] from, double[] to) {
        int index = Arrays.binarySearch(from, t);
        if (index >= 0) return to[index];
        int right = -index - 1, left = right - 1;
        double fraction = (t - from[left]) / (from[right] - from[left]);
        return to[left] + fraction * (to[right] - to[left]);
    }

    synchronized long tick(long nowMs) {
        return Math.max(0, nowMs - startMs) / VoiceFaceFrames.FRAME_MS;
    }

    synchronized double strength(long nowMs) {
        return speechEnvelope(startMs + tick(nowMs) * VoiceFaceFrames.FRAME_MS);
    }

    synchronized int delay(long nowMs) {
        return VoiceFaceFrames.untilNextFrame(Math.max(0, nowMs - startMs));
    }

    int[] render(int size, long nowMs) {
        return render(VoiceStyle.FACE, size, nowMs);
    }

    int[] render(VoiceStyle style, int size, long nowMs) {
        return render(style, size, nowMs, false);
    }

    synchronized int[] render(VoiceStyle style, int size, long nowMs, boolean gemini) {
        if (style == VoiceStyle.BALL) return VoiceBallFrames.render(size, frameAt(nowMs));
        long frame = tick(nowMs);
        if (style == VoiceStyle.HALO && gemini) {
            // Fallback for previews that have only a voice turn, without a Gemini stage tracker.
            GeminiStage stage = state == State.SPEAKING && nowMs >= changedMs
                    ? GeminiStage.ANSWERING : GeminiStage.IDLE;
            return GeminiStageFrames.render(size, stage, frame);
        }
        if (style == VoiceStyle.CLOUD || style == VoiceStyle.HALO) {
            double strength = speechEnvelope(startMs + frame * VoiceFaceFrames.FRAME_MS);
            return style == VoiceStyle.HALO ? VoiceHaloFrames.render(size, frame, strength)
                    : VoiceCloudFrames.render(size, frame, strength);
        }
        long speech = state == State.SPEAKING && nowMs >= changedMs ? frame - tick(changedMs) : -1;
        return VoiceFaceFrames.render(size, frame, seed, speech);
    }
}

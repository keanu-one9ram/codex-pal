package com.codex.chatgptglyph;

/** A visual preference only. Style changes never control audio or session detection. */
enum VoiceStyle {
    FACE, BALL, CLOUD, HALO;

    static VoiceStyle parse(String saved) {
        if (HALO.name().equals(saved)) return HALO;
        if (CLOUD.name().equals(saved)) return CLOUD;
        return BALL.name().equals(saved) ? BALL : FACE;
    }

    // Only for the examples on the phone screen, never for the live Matrix.
    static long demoSpeechTick(long tick) {
        long t = tick % 294;
        return t >= 17 && t < 78 ? t - 17 : t >= 164 && t < 249 ? t - 164 : -1;
    }

    int[] demo(int size, long tick) {
        return demo(size, tick, false);
    }

    int[] demo(int size, long tick, boolean gemini) {
        return switch (this) {
            case FACE -> VoiceFaceFrames.render(size, tick, 917L, demoSpeechTick(tick));
            case BALL -> VoiceBallFrames.render(size, (double) tick);
            case CLOUD -> VoiceCloudFrames.render(size, tick, demoSpeechTick(tick) < 0 ? 0 : 1);
            case HALO -> gemini
                    ? GeminiStageFrames.render(size, GeminiStage.demo(tick).stage, tick)
                    : VoiceHaloFrames.render(size, tick, demoSpeechTick(tick) < 0 ? 0 : 1);
        };
    }
}

package com.codex.chatgptglyph;

import com.codex.chatgptglyph.ChatGptVoiceDetector.Mode;

/** Select artwork separately from the notification that owns audio measurements. */
enum VoiceOrigin {
    NONE(false), TEST(false), CHATGPT(false), GEMINI_LIVE(true), GEMINI_PANEL(true);

    final boolean gemini;
    VoiceOrigin(boolean gemini) { this.gemini = gemini; }

    static VoiceOrigin select(Mode effective, boolean testing, Mode notification,
                              String notificationOwner, boolean geminiPanel) {
        if (effective != Mode.VOICE) return NONE;
        if (testing) return TEST;
        if (notification == Mode.VOICE)
            return ChatGptVoiceDetector.isGeminiHost(notificationOwner) ? GEMINI_LIVE : CHATGPT;
        return geminiPanel ? GEMINI_PANEL : CHATGPT;
    }
}

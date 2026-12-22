package com.codex.chatgptglyph;

/** One visible Google/Gemini window. No screen text, assistant replies or audio. */
final class GeminiVoicePanel {
    private static final String GOOGLE_ID = ChatGptVoiceDetector.GOOGLE_PACKAGE + ":id/assistant_robin_";
    private static final String GEMINI_ID = ChatGptVoiceDetector.GEMINI_PACKAGE + ":id/assistant_robin_";
    private static final String FLOATY = "com.google.android.apps.search.assistant.surfaces.voice.robin"
            + ".ui.floaty.activity.FloatyActivity";

    private GeminiVoicePanel() {}

    static boolean host(CharSequence pkg) {
        return pkg != null && (ChatGptVoiceDetector.GOOGLE_PACKAGE.contentEquals(pkg)
                || ChatGptVoiceDetector.GEMINI_PACKAGE.contentEquals(pkg));
    }

    // Activity class is supplied by TYPE_WINDOW_STATE_CHANGED, not by the root View.
    // Bind the signal to the exact system window so an unrelated Google screen cannot inherit it.
    static final class FloatyWindow {
        private int id = -1;
        private long pendingUntil;

        boolean opened(CharSequence pkg, CharSequence activity, int windowId, long now) {
            if (!host(pkg) || activity == null || !FLOATY.contentEquals(activity) || windowId < 0)
                return false;
            id = windowId;
            pendingUntil = now + 900;
            return true;
        }

        boolean visible(int windowId, boolean focused, boolean active) {
            if (id < 0 || id != windowId || (!focused && !active)) return false;
            pendingUntil = 0;
            return true;
        }

        boolean awaitingWindow(long now) {
            return id >= 0 && now < pendingUntil;
        }

        void removed(int windowId) {
            if (windowId == id) reset();
        }

        void reset() {
            id = -1;
            pendingUntil = 0;
        }
    }

    // A generic VoiceInteractionSession also hosts the legacy Google Assistant.
    // Require a Gemini panel or an active dictation control, never a plain mic button.
    static boolean matches(String id, boolean assistantWindow, boolean activeMic) {
        if (id == null) return false;
        String name;
        if (id.startsWith(GOOGLE_ID)) name = id.substring(GOOGLE_ID.length());
        else if (id.startsWith(GEMINI_ID)) name = id.substring(GEMINI_ID.length());
        else return false;
        return switch (name) {
            case "floaty_root_container", "floaty_host_fragment_container", "floaty_plate",
                 "floaty_input", "floaty_input_mini", "floaty_input_controls",
                 "floaty_single_line_input_box", "floaty_single_line_mic_button",
                 "floaty_open_voice_chat_button", "floaty_single_line_combined_input_button",
                 "floaty_background_glow", "floaty_processing_status", "floaty_response_content",
                 "floaty_response_header", "floaty_tts_button", "floaty_dismiss_button",
                 "rail_root_view", "rail_p6glow_view", "rail_transcription_text_view",
                 "input_collapsed_text_half_sheet", "input_collapsed_text_mini_sheet",
                 "chat_input_half_sheet", "mic_background_pulse" -> true;
            case "input_mic_button", "chat_input_mic_btn", "mic_button", "fabs_mic_icon" ->
                    assistantWindow || activeMic;
            case "input_root_view", "input_edit_text", "input_actionbar_fabs_container",
                 "input_collapsed_action_bar", "input_button_container" -> assistantWindow;
            default -> false;
        };
    }
}

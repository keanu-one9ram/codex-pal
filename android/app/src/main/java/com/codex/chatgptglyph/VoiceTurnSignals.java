package com.codex.chatgptglyph;

import android.app.Notification;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.service.notification.StatusBarNotification;

import java.util.Locale;

import static com.codex.chatgptglyph.VoiceTempo.State;
import static com.codex.chatgptglyph.VoiceTempo.State.*;

/** Only explicit assistant turn markers. A call, an open mic or a player is not a turn. */
final class VoiceTurnSignals {
    private VoiceTurnSignals() {}

    static boolean preferCandidate(boolean hasToken, State turn, boolean nextHasToken, State next) {
        if (hasToken != nextHasToken) return nextHasToken;
        return turn == UNKNOWN && next != UNKNOWN;
    }

    static MediaSession.Token mediaToken(StatusBarNotification sbn) {
        if (!ChatGptVoiceDetector.isVoiceSession(sbn)) return null;
        try {
            Notification n = sbn.getNotification();
            return n.extras == null ? null : n.extras.getParcelable(
                    Notification.EXTRA_MEDIA_SESSION, MediaSession.Token.class);
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    // The title may identify a conversation. Only compare status fields to exact labels.
    static State fromMedia(MediaMetadata metadata) {
        if (metadata == null) return UNKNOWN;
        MediaDescription description = metadata.getDescription();
        State subtitle = label(description.getSubtitle());
        State detail = label(description.getDescription());
        if (subtitle != UNKNOWN && detail != UNKNOWN && subtitle != detail) return UNKNOWN;
        if (subtitle != UNKNOWN) return subtitle;
        if (detail != UNKNOWN) return detail;
        // A display title can suppress Android's usual artist-as-subtitle fallback.
        return label(metadata.getText(MediaMetadata.METADATA_KEY_ARTIST));
    }

    static State control(CharSequence state, CharSequence description, CharSequence buttonLabel) {
        State explicit = label(state);
        if (explicit != UNKNOWN) return explicit;
        explicit = label(description);
        if (explicit != UNKNOWN) return explicit;
        return interruptAction(buttonLabel) ? SPEAKING : UNKNOWN;
    }

    static State fromNotification(StatusBarNotification sbn) {
        if (!ChatGptVoiceDetector.isVoiceSession(sbn)) return UNKNOWN;
        Notification n = sbn.getNotification();
        if (n.extras != null) {
            State s = label(n.extras.getCharSequence("android.shortCriticalText"));
            if (s != UNKNOWN) return s;
            // Live keeps "Listening…" even throughout an assistant reply. It
            // describes the open mic, so it must never suppress the output meter.
            if (ChatGptVoiceDetector.isGeminiHost(sbn.getPackageName())) {
                s = label(n.extras.getCharSequence(Notification.EXTRA_TEXT));
                if (s == SPEAKING) return s;
            }
            s = label(n.extras.getCharSequence(Notification.EXTRA_TITLE));
            if (s != UNKNOWN) return s;
            s = label(n.extras.getCharSequence(Notification.EXTRA_SUB_TEXT));
            if (s != UNKNOWN) return s;
        }
        if (n.actions != null) {
            for (Notification.Action action : n.actions) {
                if (action != null && interruptAction(action.title)) return SPEAKING;
            }
        }
        return UNKNOWN;
    }

    private static String normalized(CharSequence value) {
        if (value == null || value.length() > 60) return "";
        String text = value.toString().trim().toLowerCase(Locale.ROOT);
        if (text.endsWith("...")) text = text.substring(0, text.length()-3);
        while (text.endsWith("…")) text = text.substring(0, text.length()-1);
        return text.trim();
    }

    /** One snapshot of clickable ChatGPT controls. Never carry evidence between windows. */
    static final class CallControls {
        private boolean hangUp, genericEnd, micToggle;

        void observe(CharSequence description, CharSequence buttonLabel) {
            // A single button with both a description and text can only fill one role.
            if (!accept(description)) accept(buttonLabel);
        }

        private boolean accept(CharSequence label) {
            switch (normalized(label)) {
                case "end voice", "end voice mode", "exit voice", "exit voice mode", "end call",
                     "hang up", "end voice conversation", "结束通话", "挂断", "退出语音", "结束语音",
                     "结束语音模式", "结束语音对话", "結束通話", "掛斷", "結束語音", "退出語音",
                     "結束語音模式", "結束語音對話", "通話を終了", "音声モードを終了" -> hangUp = true;
                case "end", "stop conversation", "end conversation", "结束", "结束对话",
                     "結束", "結束對話", "終了" -> genericEnd = true;
                case "mute", "unmute", "mute microphone", "unmute microphone", "mute mic", "unmute mic",
                     "turn microphone on", "turn microphone off", "turn on microphone", "turn off microphone",
                     "静音", "取消静音", "麦克风静音", "关闭麦克风", "打开麦克风", "开启麦克风",
                     "靜音", "取消靜音", "關閉麥克風", "開啟麥克風",
                     "ミュート", "ミュートを解除", "マイクをオンにする", "マイクをオフにする" -> micToggle = true;
                default -> { return false; }
            }
            return true;
        }

        boolean inCall() {
            return hangUp || (genericEnd && micToggle);
        }
    }

    static boolean interruptAction(CharSequence value) {
        return switch (normalized(value)) {
            case "tap to interrupt", "interrupt", "interrupt chatgpt", "stop speaking", "tap to stop speaking",
                 "tap to interrupt chatgpt", "interrupt response",
                 "点击打断", "点击以打断", "轻触打断", "点按打断", "点按以打断", "停止朗读", "點按以打斷",
                 "点击打断 chatgpt", "点按以打断 chatgpt", "打断 chatgpt", "停止说话",
                 "タップして中断" -> true;
            default -> false;
        };
    }

    static State label(CharSequence value) {
        return switch (normalized(value)) {
            case "speaking", "chatgpt speaking", "chatgpt is speaking", "chatgpt is talking",
                 "gemini speaking", "gemini is speaking", "gemini is talking", "gemini talking",
                 "gemini 正在说话", "gemini正在说话", "gemini 正在說話", "gemini正在說話",
                 "talking", "chatgpt talking", "speaking, tap to interrupt", "speaking. tap to interrupt",
                 "正在说话", "正在讲话", "正在朗读", "chatgpt 正在说话", "chatgpt 正在讲话", "chatgpt 正在朗读",
                 "正在说话，点按以打断", "正在说话，点击打断",
                 "正在說話", "chatgpt 正在說話", "読み上げ中", "発話中" -> SPEAKING;
            case "listening", "chatgpt listening", "chatgpt is listening", "thinking",
                 "gemini listening", "gemini is listening", "gemini is thinking",
                 "gemini 正在聆听", "gemini正在聆听", "gemini 正在聆聽", "gemini正在聆聽",
                 "chatgpt is thinking", "正在聆听", "正在倾听", "正在听", "正在收听", "聆听中",
                 "正在思考", "思考中", "chatgpt 正在聆听", "chatgpt 正在思考", "chatgpt 正在听",
                 "chatgpt 正在倾听", "正在聆聽", "正在聽", "聆聽中",
                 "聞き取り中", "聞いています", "考え中" -> SILENT;
            default -> interruptAction(value) ? SPEAKING : UNKNOWN;
        };
    }
}

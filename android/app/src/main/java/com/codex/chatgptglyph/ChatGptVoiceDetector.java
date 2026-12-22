package com.codex.chatgptglyph;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;

import java.util.Locale;

final class ChatGptVoiceDetector {
    static final String CHATGPT_PACKAGE = "com.openai.chatgpt";
    // Gemini Live is hosted by the Google app on A024. Search, dictation and the
    // regular Assistant do not own this dedicated Live service channel.
    static final String GOOGLE_PACKAGE = "com.google.android.googlequicksearchbox";
    static final String GEMINI_PACKAGE = "com.google.android.apps.bard";
    private static final String GEMINI_CHANNEL = "convmode_notification_channel_id";
    private static final String VOICE_CHANNEL = "voice_mode_ongoing";
    private static final String VOICE_CHANNEL_V2 = "voice_mode_ongoing_v2";
    private static final String CODEX_VOICE_CHANNEL = "codex_realtime_voice";
    private static final String REMOTE_CONTROL_CHANNEL = "codex_remote_session";

    enum Mode {
        NONE,
        VOICE,
        REMOTE_CONTROL,
        REMOTE_WORKING,
        REMOTE_NEEDS_INPUT,
        REMOTE_READY_REVIEW
    }

    private static final String[] REMOTE_NEEDS_INPUT_TERMS = {
            "needs input", "need input", "action needed", "input required",
            "questions to proceed", "question to proceed",
            "需要输入", "需要操作", "需要回答", "回答问题后继续",
            "需要輸入", "需要操作", "需要回答", "回答問題後繼續"
    };

    private static final String[] REMOTE_READY_REVIEW_TERMS = {
            "ready to review", "ready for review", "review ready", "awaiting review",
            "needs review", "已完成", "已完成待查看",
            "可以审阅", "可供审阅", "准备好审阅", "等待审阅", "待审阅", "可审查", "待检查",
            "可以審閱", "可供審閱", "準備好審閱", "等待審閱", "待審閱"
    };

    private static final String[] REMOTE_WORKING_TERMS = {
            "codex is working", "tasks running", "task running", "working", "running",
            "codex 正在工作", "正在工作", "任务运行中", "任务正在运行", "处理中", "處理中", "執行中", "正在執行"
    };

    private static final String[] VOICE_TERMS = {
            "voice", "conversation", "speaking", "listening", "talk", "audio", "microphone", "mic",
            "语音", "通话", "对话", "正在聆听", "正在收听", "正在说话", "麦克风",
            "語音", "通話", "對話", "聆聽", "マイク", "音声", "会話"
    };

    private static final String[] REMOTE_CONTROL_TERMS = {
            "remote control", "remote access", "remote connection", "remote session",
            "connected host", "host connected", "connected to", "codex",
            "远程控制", "远程访问", "远程连接", "远程会话", "远端控制", "远端访问", "主机已连接",
            "遠端控制", "遠端存取", "遠端連線", "遠端工作階段", "主機已連線"
    };

    private static final String[] VOICE_UI_TERMS = {
            "voice mode", "end voice", "exit voice", "mute", "unmute", "listening", "speaking",
            "stop conversation", "voice", "microphone",
            "语音模式", "结束语音", "退出语音", "静音", "取消静音", "正在聆听", "正在说话", "麦克风",
            "語音模式", "結束語音", "退出語音", "靜音", "取消靜音", "正在聆聽", "麥克風"
    };

    private ChatGptVoiceDetector() {}

    /** Same playback policy for Toy/app paths, whether awake or in AOD. */
    static boolean isAnimatedMode(Mode mode) {
        return mode == Mode.VOICE || mode == Mode.REMOTE_WORKING || mode == Mode.REMOTE_NEEDS_INPUT;
    }

    static int priority(Mode mode) {
        if (mode == Mode.VOICE) return 6;
        if (mode == Mode.REMOTE_NEEDS_INPUT) return 5;
        if (mode == Mode.REMOTE_READY_REVIEW) return 4;
        if (mode == Mode.REMOTE_WORKING) return 3;
        if (mode == Mode.REMOTE_CONTROL) return 2;
        return 0;
    }

    static Mode activeMode(Mode notification, Mode foreground) {
        // Remote is Live Update only. Page text (including our own replies) isn't task state.
        Mode voiceForeground = foreground == Mode.VOICE ? Mode.VOICE : Mode.NONE;
        Mode mode = priority(notification) >= priority(voiceForeground) ? notification : voiceForeground;
        return mode == Mode.REMOTE_CONTROL ? Mode.NONE : mode;
    }

    static boolean isChatGptNotification(StatusBarNotification sbn) {
        return sbn != null && CHATGPT_PACKAGE.equals(sbn.getPackageName());
    }

    static boolean isGeminiHost(String pkg) {
        return GOOGLE_PACKAGE.equals(pkg) || GEMINI_PACKAGE.equals(pkg);
    }

    static boolean isVoiceSession(StatusBarNotification sbn) {
        return classify(sbn) == Mode.VOICE;
    }

    static boolean isRemoteControlSession(StatusBarNotification sbn) {
        return isRemoteMode(classify(sbn));
    }

    static boolean isRemoteMode(Mode mode) {
        return mode == Mode.REMOTE_CONTROL
                || mode == Mode.REMOTE_WORKING
                || mode == Mode.REMOTE_NEEDS_INPUT
                || mode == Mode.REMOTE_READY_REVIEW;
    }

    static boolean isRealtimeSessionNotification(StatusBarNotification sbn) {
        if (!isSessionChannelNotification(sbn)) return false;
        Notification notification = sbn.getNotification();
        if (notification == null || (notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return false;
        return (notification.flags & (Notification.FLAG_ONGOING_EVENT
                | Notification.FLAG_FOREGROUND_SERVICE)) != 0;
    }

    // The same allowlist must gate posted/removed callbacks and active-session scans.
    private static boolean isVoiceChannel(String channel) {
        return VOICE_CHANNEL.equals(channel) || VOICE_CHANNEL_V2.equals(channel)
                || CODEX_VOICE_CHANNEL.equals(channel);
    }

    static boolean isSessionChannelNotification(StatusBarNotification sbn) {
        if (sbn == null || sbn.getNotification() == null) return false;
        String channel = sbn.getNotification().getChannelId();
        if (isChatGptNotification(sbn)) return REMOTE_CONTROL_CHANNEL.equals(channel) || isVoiceChannel(channel);
        return isGeminiHost(sbn.getPackageName()) && GEMINI_CHANNEL.equals(channel);
    }

    static Mode classify(StatusBarNotification sbn) {
        if (!isRealtimeSessionNotification(sbn)) return Mode.NONE;
        Notification notification = sbn.getNotification();
        String channel = notification.getChannelId();
        if (isVoiceChannel(channel) || GEMINI_CHANNEL.equals(channel)) return Mode.VOICE;
        if (REMOTE_CONTROL_CHANNEL.equals(channel)) {
            String criticalState = valueOf(notification.extras
                    .getCharSequence("android.shortCriticalText"));
            Mode state = classifyRemoteStatus(criticalState);
            if (state != Mode.NONE) return state;
            // Title is the fallback status label. EXTRA_TEXT/BIG_TEXT contain task names
            // or conversation text and must never override the dedicated status.
            state = classifyRemoteStatus(valueOf(notification.extras.getCharSequence(Notification.EXTRA_TITLE)));
            if (state != Mode.NONE) return state;
            return Mode.REMOTE_CONTROL;
        }
        return Mode.NONE;
    }

    static Mode classifyRemoteStatus(String text) {
        String state = text.toLowerCase(Locale.ROOT);
        if (containsAny(state, REMOTE_NEEDS_INPUT_TERMS)) return Mode.REMOTE_NEEDS_INPUT;
        if (containsAny(state, REMOTE_WORKING_TERMS)) return Mode.REMOTE_WORKING;
        if (containsAny(state, REMOTE_READY_REVIEW_TERMS)
                || state.equals("ready") || state.equals("review")) return Mode.REMOTE_READY_REVIEW;
        return Mode.NONE;
    }

    static String describe(StatusBarNotification sbn) {
        if (sbn == null) return "尚未观察到 ChatGPT 通知";
        Notification n = sbn.getNotification();
        String channel = n == null || n.getChannelId() == null ? "-" : n.getChannelId();
        String category = n == null || n.category == null ? "-" : n.category;
        return "mode=" + classify(sbn) + "\nchannel=" + channel
                + "\ncategory=" + category + "\ntext=" + searchableText(sbn);
    }

    static Mode classifyUi(String uiText) {
        if (uiText == null || uiText.isEmpty()) return Mode.NONE;
        String haystack = uiText.toLowerCase(Locale.ROOT);
        // Don't parse Remote labels or chat prose from accessibility windows.
        for (String term : VOICE_UI_TERMS) {
            if (haystack.contains(term)) return Mode.VOICE;
        }
        return Mode.NONE;
    }

    private static String searchableText(StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        if (n == null) return "";
        Bundle extras = n.extras;
        StringBuilder value = new StringBuilder("ChatGPT ");
        append(value, extras.getCharSequence(Notification.EXTRA_TITLE));
        // Diagnostics retain only realtime status metadata, never reply/task bodies.
        // This field carries "Working" in current Codex Remote notifications.
        // It is not exposed as a public SDK constant at compileSdk 35.
        append(value, extras.getCharSequence("android.shortCriticalText"));
        append(value, n.getChannelId());
        append(value, n.category);
        return value.toString().trim();
    }

    private static void append(StringBuilder target, CharSequence value) {
        if (value != null && value.length() > 0) target.append(value).append(' ');
    }

    private static String valueOf(CharSequence value) {
        return value == null ? "" : value.toString();
    }

    private static boolean containsAny(String value, String[] terms) {
        for (String term : terms) {
            if (value.contains(term)) return true;
        }
        return false;
    }
}

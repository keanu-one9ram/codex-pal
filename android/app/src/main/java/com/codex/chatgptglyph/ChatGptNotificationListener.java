package com.codex.chatgptglyph;

import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.content.Context;
import android.content.ComponentName;
import android.media.session.MediaSession;
import android.os.Handler;
import android.os.Looper;

import java.io.FileDescriptor;
import java.io.PrintWriter;

public class ChatGptNotificationListener extends NotificationListenerService {
    private static volatile ChatGptNotificationListener active;
    private final Handler main = new Handler(Looper.getMainLooper());
    private String watchedKey;
    private long watchedPostTime;
    // The system may replace a notification under the same key on a different
    // channel. Only verify the selected Voice notification while a call is live.
    private final Runnable verifyCall = this::verifyCall;

    private void verifyCall() {
        if (active != this || watchedKey == null) return;
        try {
            StatusBarNotification[] current = getActiveNotifications(new String[]{watchedKey});
            if (current != null && current.length == 1 && ChatGptVoiceDetector.isVoiceSession(current[0])
                    && current[0].getPostTime() == watchedPostTime) {
                main.postDelayed(verifyCall, 2500);
                return;
            }
        } catch (RuntimeException ignored) { /* Reconcile below during reconnect. */ }
        evaluateNotifications();
    }

    @Override protected void dump(FileDescriptor fd, PrintWriter writer, String[] args) {
        if (BuildConfig.DEBUG && args != null && args.length == 1 && "voice".equals(args[0])) {
            writer.println("PalVoice " + GlyphMatrixController.get(this).voiceDebug());
            return;
        }
        super.dump(fd, writer, args);
    }

    static void requestEvaluation(Context context) {
        ChatGptNotificationListener listener = active;
        if (listener != null) listener.evaluateNotifications();
        else {
            try {
                requestRebind(new ComponentName(context, ChatGptNotificationListenerV2.class));
            } catch (SecurityException ignored) {
                // The Toy still works without notification access; setup explains the permission.
            }
        }
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        active = this;
        // Process startup clears stale service flags, so initialize before recording this binding.
        GlyphMatrixController.get(this);
        getSharedPreferences("status", MODE_PRIVATE).edit()
                .putBoolean("notification_listener_connected", true)
                .apply();
        evaluateNotifications();
    }

    @Override
    public void onListenerDisconnected() {
        detach();
        super.onListenerDisconnected();
    }

    private void detach() {
        main.removeCallbacks(verifyCall);
        watchedKey = null;
        if (active != this) return;
        active = null;
        getSharedPreferences("status", MODE_PRIVATE).edit()
                .putBoolean("notification_listener_connected", false)
                .putInt("active_chatgpt_notifications", 0)
                .apply();
        GlyphMatrixController.get(this).setNotificationMode(ChatGptVoiceDetector.Mode.NONE);
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (ChatGptVoiceDetector.isSessionChannelNotification(sbn)
                || (watchedKey != null && sbn != null && watchedKey.equals(sbn.getKey()))) evaluateNotifications();
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        // Re-evaluate even a final non-ongoing replacement of a session notification.
        if (ChatGptVoiceDetector.isSessionChannelNotification(sbn)) evaluateNotifications();
    }

    private void evaluateNotifications() {
        if (active != this) return;
        VoiceTempo.State turn = VoiceTempo.State.UNKNOWN;
        ChatGptVoiceDetector.Mode detected = ChatGptVoiceDetector.Mode.NONE;
        String voiceKey = null;
        String voicePackage = null;
        long postTime = 0;
        MediaSession.Token token = null;
        int activeChatGptCount = 0;
        try {
            StatusBarNotification[] notifications = getActiveNotifications();
            if (notifications != null) {
                for (StatusBarNotification notification : notifications) {
                    if (!ChatGptVoiceDetector.isRealtimeSessionNotification(notification)) continue;
                    if (ChatGptVoiceDetector.isChatGptNotification(notification)) activeChatGptCount++;
                    ChatGptVoiceDetector.Mode candidate = ChatGptVoiceDetector.classify(notification);
                    if (candidate == ChatGptVoiceDetector.Mode.VOICE) {
                        VoiceTempo.State nextTurn = VoiceTurnSignals.fromNotification(notification);
                        MediaSession.Token nextToken = VoiceTurnSignals.mediaToken(notification);
                        // A plain ongoing call can precede the status-bearing notification.
                        // Keep each token paired with its own notification and turn.
                        if (voiceKey != null && !VoiceTurnSignals.preferCandidate(
                                token != null, turn, nextToken != null, nextTurn)) continue;
                        voiceKey = notification.getKey();
                        voicePackage = notification.getPackageName();
                        postTime = notification.getPostTime();
                        turn = nextTurn;
                        token = nextToken;
                        detected = candidate;
                    } else if (modePriority(candidate) > modePriority(detected)) {
                        detected = candidate;
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // The listener can briefly be disconnected while notification access is toggled.
            detected = ChatGptVoiceDetector.Mode.NONE;
            voiceKey = null;
            voicePackage = null;
            token = null;
            activeChatGptCount = 0;
        }
        if (active != this) return;
        watchedKey = voiceKey;
        watchedPostTime = postTime;
        main.removeCallbacks(verifyCall);
        if (watchedKey != null) main.postDelayed(verifyCall, 2500);
        getSharedPreferences("status", MODE_PRIVATE).edit()
                .putInt("active_chatgpt_notifications", activeChatGptCount)
                .putString("notification_mode", detected.name())
                .remove("last_chatgpt_notification")
                .putString("last_chatgpt_mode", detected.name())
                .apply();
        GlyphMatrixController.get(this).setNotificationMode(detected, turn, voiceKey, token, voicePackage);
    }

    private int modePriority(ChatGptVoiceDetector.Mode mode) {
        return ChatGptVoiceDetector.priority(mode);
    }

    @Override public void onDestroy() {
        detach();
        super.onDestroy();
    }

}

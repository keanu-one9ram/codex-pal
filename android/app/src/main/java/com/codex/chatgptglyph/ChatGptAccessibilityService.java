package com.codex.chatgptglyph;

import android.accessibilityservice.AccessibilityService;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.io.FileDescriptor;
import java.io.PrintWriter;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

public final class ChatGptAccessibilityService extends AccessibilityService {
    private static final int MAX_NODES = 500;
    private static final String PACKAGE = ChatGptVoiceDetector.CHATGPT_PACKAGE;
    private static final long CHECK_MS = 120;
    private static final long PANEL_RECHECK_MS = 450;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final GeminiVoicePanel.FloatyWindow floaty = new GeminiVoicePanel.FloatyWindow();
    // In-memory counters only. Never log labels, window titles, input or conversation data.
    private int panelEvents, panelWindowHits, panelControlHits;

    private final Runnable inspectRunnable = this::inspectActiveWindow;
    private final Runnable recheckRunnable = this::inspectActiveWindow;

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        handler.post(inspectRunnable);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        CharSequence pkg = event.getPackageName();
        int type = event.getEventType();
        if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED
                && (event.getWindowChanges() & AccessibilityEvent.WINDOWS_CHANGE_REMOVED) != 0) {
            floaty.removed(event.getWindowId());
        }
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && floaty.opened(pkg, event.getClassName(), event.getWindowId(), SystemClock.uptimeMillis())) {
            panelEvents++;
            handler.removeCallbacks(inspectRunnable);
            handler.removeCallbacks(recheckRunnable);
            handler.post(inspectRunnable);
            return;
        }
        if (pkg == null || (!PACKAGE.contentEquals(pkg) && !GeminiVoicePanel.host(pkg))) {
            // System overlays also fire content changes. Check the focused package on window changes.
            if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                    && event.getEventType() != AccessibilityEvent.TYPE_WINDOWS_CHANGED) return;
        }
        // Throttle rather than postpone inspection forever on animated screens.
        if (!handler.hasCallbacks(inspectRunnable)) {
            handler.removeCallbacks(recheckRunnable);
            handler.postDelayed(inspectRunnable, CHECK_MS);
        }
    }

    private void clear() {
        floaty.reset();
        handler.removeCallbacks(inspectRunnable);
        handler.removeCallbacks(recheckRunnable);
        GlyphMatrixController.get(this).setAccessibilityMode(
                ChatGptVoiceDetector.Mode.NONE, VoiceTempo.State.UNKNOWN);
    }

    @Override public void onInterrupt() { clear(); }

    @Override protected void dump(FileDescriptor fd, PrintWriter writer, String[] args) {
        if (BuildConfig.DEBUG && args != null && args.length == 1 && "panel".equals(args[0])) {
            writer.println("PalPanel floatyEvents=" + panelEvents + " windowHits=" + panelWindowHits
                    + " controlHits=" + panelControlHits);
            return;
        }
        super.dump(fd, writer, args);
    }

    @Override public boolean onUnbind(android.content.Intent intent) {
        clear();
        return super.onUnbind(intent);
    }

    private void inspectActiveWindow() {
        handler.removeCallbacks(recheckRunnable);
        if (!getSystemService(PowerManager.class).isInteractive()
                || !getSharedPreferences("status", MODE_PRIVATE).getBoolean("feature_enabled", true)) {
            clear();
            return;
        }
        try {
            inspectVoiceWindow();
        } catch (IllegalStateException | SecurityException lostWindow) {
            clear();
        }
    }

    private void inspectVoiceWindow() {
        // The bottom panel on A024 is a separate Google activity. Its Compose
        // controls need not expose any resource IDs or even a usable root.
        List<AccessibilityWindowInfo> windows = getWindows();
        for (AccessibilityWindowInfo window : windows) {
            if (floaty.visible(window.getId(), window.isFocused(), window.isActive())) {
                panelWindowHits++;
                showGemini();
                return;
            }
        }
        // Window events can arrive before the new window enters the interactive list.
        if (floaty.awaitingWindow(SystemClock.uptimeMillis())) {
            handler.postDelayed(recheckRunnable, CHECK_MS);
            return;
        }
        floaty.reset();
        AccessibilityNodeInfo root = getRootInActiveWindow();
        // The assistant can own focus while the launcher remains the active app.
        // Only inspect the foreground host, never a background Google window.
        boolean assistantWindow = false;
        for (AccessibilityWindowInfo window : windows) {
            if (!window.isFocused() && !window.isActive()) continue;
            if (window.getTitle() == null || !"VoiceInteractionSession".contentEquals(window.getTitle())) continue;
            if (root == null || root.getWindowId() != window.getId()) {
                root = window.getRoot();
            }
            assistantWindow = true;
            break;
        }
        if (root != null && GeminiVoicePanel.host(root.getPackageName())) {
            if (showsGeminiPanel(root, assistantWindow)) {
                panelControlHits++;
                showGemini();
            } else clear();
            return;
        }
        if (root == null || root.getPackageName() == null || !PACKAGE.contentEquals(root.getPackageName())) {
            clear();
            return;
        }

        // Inspect control metadata only. No edit fields, message bodies or transcript text.
        Deque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int count = 0;
        VoiceTurnSignals.CallControls controls = new VoiceTurnSignals.CallControls();
        boolean speaking = false, silent = false;
        while (!queue.isEmpty() && count++ < MAX_NODES) {
            AccessibilityNodeInfo node = queue.removeFirst();
            if (node.getPackageName() == null || !PACKAGE.contentEquals(node.getPackageName())) continue;
            if (node.isVisibleToUser() && !node.isEditable() && !node.isPassword() && node.isEnabled()) {
                CharSequence desc = node.getContentDescription();
                CharSequence state = node.getStateDescription();
                // A text-only interrupt button can lack a content description. Never
                // inspect message text, captions, editable inputs or arbitrary views.
                boolean button = node.isClickable() && "android.widget.Button".equals(node.getClassName());
                CharSequence buttonLabel = button ? node.getText() : null;
                if (node.isClickable()) controls.observe(desc, buttonLabel);
                VoiceTempo.State match = VoiceTurnSignals.control(state, desc, buttonLabel);
                if (match == VoiceTempo.State.SPEAKING) speaking = true;
                if (match == VoiceTempo.State.SILENT) silent = true;
                for (AccessibilityNodeInfo.AccessibilityAction a : node.getActionList()) {
                    if (a.getLabel() == null) continue;
                    if (VoiceTurnSignals.interruptAction(a.getLabel())) speaking = true;
                }
            }
            for (int i = 0; i < node.getChildCount() && count + queue.size() < MAX_NODES; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) queue.addLast(child);
            }
        }
        // A ChatGPT launcher labelled "Voice" and dictation are not active calls.
        VoiceTempo.State turn = speaking == silent ? VoiceTempo.State.UNKNOWN
                : speaking ? VoiceTempo.State.SPEAKING : VoiceTempo.State.SILENT;
        boolean inCall = controls.inCall();
        GlyphMatrixController.get(this).setAccessibilityMode(inCall ? ChatGptVoiceDetector.Mode.VOICE
                : ChatGptVoiceDetector.Mode.NONE, inCall ? turn : VoiceTempo.State.UNKNOWN);
        // No marker while idle is common. Recheck in case the first speaking
        // control appears without an accessibility event. A real event preempts this.
        if (inCall) handler.postDelayed(recheckRunnable, turn == VoiceTempo.State.UNKNOWN ? 800 : 400);
    }

    private void showGemini() {
        GlyphMatrixController.get(this).setAccessibilityMode(
                ChatGptVoiceDetector.Mode.VOICE, VoiceTempo.State.UNKNOWN, true);
        handler.postDelayed(recheckRunnable, PANEL_RECHECK_MS);
    }

    static boolean showsGeminiPanel(AccessibilityNodeInfo root, boolean assistantWindow) {
        Deque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int checked = 0;
        while (!queue.isEmpty() && checked++ < MAX_NODES) {
            AccessibilityNodeInfo node = queue.removeFirst();
            if (!GeminiVoicePanel.host(node.getPackageName()) || node.isPassword()) continue;
            // Gemini matching uses identifiers and control flags only, even for Compose.
            if (node.isVisibleToUser() && GeminiVoicePanel.matches(node.getViewIdResourceName(),
                    assistantWindow, node.isSelected() || node.isChecked())) return true;
            for (int i = 0; i < node.getChildCount() && checked + queue.size() < MAX_NODES; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) queue.addLast(child);
            }
        }
        return false;
    }
}

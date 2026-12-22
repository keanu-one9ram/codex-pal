package com.codex.chatgptglyph;

import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.session.MediaSession;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;

import com.nothing.ketchum.Common;
import com.nothing.ketchum.Glyph;
import com.nothing.ketchum.GlyphMatrixManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

final class GlyphMatrixController {
    private static final String TAG = "ChatGPTGlyph";
    private static final long FRAME_DELAY_MS = 130L;
    private static final long FALLBACK_WORKING_FRAME_DELAY_MS = 200L;
    private static final long FOREGROUND_HANDOFF_DELAY_MS = 2_000L;
    private static final long PANEL_HANDOFF_DELAY_MS = 350L;
    private static final int BRIGHT = 255;
    private static final int DIM = 90;
    @SuppressLint("StaticFieldLeak") // Singleton retains application context only.
    private static volatile GlyphMatrixController instance;

    private final Context context;
    private final SharedPreferences preferences;
    private final HandlerThread renderThread = new HandlerThread("ChatGPTGlyphRenderer");
    private final Handler handler;
    private final GlyphMatrixManager manager;
    private final JsonAnimationFrames workingAnimationFrames;
    private final JsonAnimationFrames needsInputAnimationFrames;

    private boolean featureEnabled;
    private boolean alwaysRespond;
    private volatile boolean voiceFollow;
    private volatile VoiceStyle voiceStyle;
    private volatile VoiceStyle geminiStyle;
    private String voicePackage;
    private boolean screenGemini;
    private volatile VoiceOrigin voiceOrigin = VoiceOrigin.NONE;
    private final VoiceAudioMonitor voiceAudio;
    private final GeminiStageMonitor geminiStages;
    private final VoiceMediaMonitor voiceMedia;
    private MediaSession.Token mediaToken;
    // This ephemeral identity is supplied only by a live notification scan, never a preview.
    private String voiceSession;
    private boolean audioEligible;
    private volatile VoiceFollowPolicy.Source tempoSource = VoiceFollowPolicy.Source.OFF;
    private boolean autoRotate;
    private int textRotation;
    private boolean rotationServiceRequested;
    private boolean rotationSensingRequested;
    private Object toyOwner;
    private GlyphDisplayPolicy.Route route = GlyphDisplayPolicy.Route.OFF;
    private final Edition quotaProvider;
    private boolean initialized;
    private boolean connected;
    private boolean registered;
    private ChatGptVoiceDetector.Mode notificationMode = ChatGptVoiceDetector.Mode.NONE;
    private ChatGptVoiceDetector.Mode accessibilityMode = ChatGptVoiceDetector.Mode.NONE;
    private ChatGptVoiceDetector.Mode testMode = ChatGptVoiceDetector.Mode.NONE;
    private ChatGptVoiceDetector.Mode displayedMode = ChatGptVoiceDetector.Mode.NONE;
    private final VoiceTempo voiceTempo = new VoiceTempo();
    private final GeminiFade haloFade = new GeminiFade();
    private volatile GeminiFade.Frame publishedFade;
    private boolean fadingToOff;
    private VoiceTempo.State testTurn = VoiceTempo.State.UNKNOWN;
    private VoiceTempo.State notificationTurn = VoiceTempo.State.UNKNOWN;
    private VoiceTempo.State screenTurn = VoiceTempo.State.UNKNOWN;
    private volatile VoiceTempo.State currentTurn = VoiceTempo.State.UNKNOWN;
    private boolean animationRunning;
    volatile long testUntilElapsed;
    private int frameIndex;
    private long lastFrameDiagnostic;
    // Debug evidence for the latest Gemini Halo session only. One bit per pattern
    // accepted by the SDK, no audio, time series or persistence.
    private volatile int haloPatterns;
    private final Runnable clearAccessibilityModeRunnable;
    private final Runnable reconnectRunnable = this::reconnect;

    private void reconnect() {
        if (connected) return;
        try { manager.unInit(); } catch (RuntimeException ignored) { /* no bound service */ }
        initialized = false;
        ensureInitialized();
    }
    private final Runnable quotaExpiredRunnable = () -> {
        if (route == GlyphDisplayPolicy.Route.TOY
                && displayedMode == ChatGptVoiceDetector.Mode.NONE) {
            animationRunning = false;
            updateAnimationState();
        }
    };

    static GlyphMatrixController get(Context context) {
        if (instance == null) {
            synchronized (GlyphMatrixController.class) {
                if (instance == null) instance = new GlyphMatrixController(context.getApplicationContext());
            }
        }
        return instance;
    }

    private GlyphMatrixController(Context context) {
        this.context = context;
        preferences = context.getSharedPreferences("status", Context.MODE_PRIVATE);
        featureEnabled = preferences.getBoolean("feature_enabled", true);
        alwaysRespond = preferences.getBoolean("always_respond", true);
        voiceFollow = preferences.getBoolean("voice_follow", false);
        voiceStyle = VoiceStyle.parse(preferences.getString("voice_style", null));
        geminiStyle = VoiceStyle.parse(preferences.getString("gemini_voice_style", VoiceStyle.HALO.name()));
        if (voiceFollow && !VoiceAudioMonitor.allowed(context)) {
            voiceFollow = false;
            preferences.edit().putBoolean("voice_follow", false).apply();
        }
        autoRotate = preferences.getBoolean("text_auto_rotate", true);
        textRotation = MatrixOrientation.migrateLegacyQuarter(
                preferences.getInt("text_rotation_quarter", 0),
                preferences.getInt("text_rotation_mapping_version", 1));
        preferences.edit().putInt("text_rotation_quarter", textRotation)
                .putInt("text_rotation_mapping_version", 2).apply();
        // Selection belongs to the current system binding, never a saved preference.
        preferences.edit().remove("last_ui_diagnostic").remove("last_chatgpt_notification")
                .remove("voice_tempo")
                .putBoolean("glyph_connected",false).putBoolean("glyph_registered",false)
                .putBoolean("toy_selected", false)
                .putBoolean("notification_listener_connected", false)
                .putString("notification_mode", "NONE")
                .putString("accessibility_mode", "NONE")
                .putString("display_mode", "NONE").putString("display_route", "OFF").apply();
        clearAccessibilityModeRunnable = () -> {
            screenTurn = VoiceTempo.State.UNKNOWN;
            screenGemini = false;
            accessibilityMode = ChatGptVoiceDetector.Mode.NONE;
            preferences.edit().putString("accessibility_mode", accessibilityMode.name()).apply();
            updateAnimationState();
        };
        renderThread.start();
        handler = new Handler(renderThread.getLooper());
        voiceAudio = new VoiceAudioMonitor(context, handler, this::onVoiceLevelChanged);
        geminiStages = new GeminiStageMonitor(context);
        voiceMedia = new VoiceMediaMonitor(context, handler, this::onVoiceMediaChanged);
        quotaProvider = new Edition(context);
        quotaProvider.setListener(() -> handler.post(() -> {
            // New account data must invalidate even a single, static quota frame.
            if (route == GlyphDisplayPolicy.Route.TOY
                    && displayedMode == ChatGptVoiceDetector.Mode.NONE) {
                animationRunning = false;
            }
            updateAnimationState();
        }));
        manager = GlyphMatrixManager.getInstance(context);
        workingAnimationFrames = JsonAnimationFrames.load(
                context, R.raw.glyph_working_animation, "glyph-design.json");
        needsInputAnimationFrames = JsonAnimationFrames.load(
                context, R.raw.glyph_needs_input_animation, "glyph-design.json (Needs input, 18 frames)");
        preferences.edit()
                .putString("working_animation_source",
                        workingAnimationFrames.isAvailable() ? "glyph-design.json" : "procedural fallback")
                .putString("working_animation_error", workingAnimationFrames.error)
                .putString("needs_input_animation_source",
                        needsInputAnimationFrames.isAvailable()
                                ? "glyph-design.json (Needs input, 18 frames)" : "unavailable")
                .putString("needs_input_animation_error", needsInputAnimationFrames.error)
                .apply();
    }

    void setFeatureEnabled(boolean enabled) {
        handler.post(() -> {
            featureEnabled = enabled;
            if (!enabled) testUntilElapsed = 0;
            preferences.edit().putBoolean("feature_enabled", enabled).apply();
            if (enabled) ensureInitialized();
            updateAnimationState();
        });
    }

    void setAlwaysRespond(boolean enabled) {
        handler.post(() -> {
            alwaysRespond = enabled;
            preferences.edit().putBoolean("always_respond", enabled).apply();
            updateAnimationState();
        });
    }

    void setVoiceFollow(boolean enabled) {
        boolean consent = enabled && VoiceAudioMonitor.allowed(context);
        preferences.edit().putBoolean("voice_follow", consent).apply();
        handler.post(() -> {
            voiceFollow = consent;
            updateAnimationState();
        });
    }

    boolean isGeminiVoice() { return voiceOrigin.gemini; }
    boolean isGeminiPanel() { return voiceOrigin == VoiceOrigin.GEMINI_PANEL; }

    VoiceStyle voiceStyle() { return voiceStyle(isGeminiVoice()); }
    VoiceStyle voiceStyle(boolean gemini) { return gemini ? geminiStyle : voiceStyle; }

    void setVoiceStyle(boolean gemini, VoiceStyle style) {
        if (voiceStyle(gemini) == style) return;
        preferences.edit().putString(gemini ? "gemini_voice_style" : "voice_style", style.name()).apply();
        // Both renderers sample this preference on the next frame. Keep the current turn intact.
        if (gemini) {
            geminiStyle = style;
            handler.post(this::updateAnimationState);
        }
        else voiceStyle = style;
    }

    VoiceAudioMonitor.Status voiceAudioStatus() {
        return voiceFollow ? voiceAudio.status() : VoiceAudioMonitor.Status.OFF;
    }
    int voiceDeviceType() { return voiceAudio.deviceType(); }
    int voiceRmsMb() { return voiceAudio.rmsMb(); }
    int voiceThresholdMb() { return voiceAudio.thresholdMb(); }
    String voiceTempoSource() { return tempoSource.name(); }
    GeminiStage geminiStage() { return geminiStages.pose().stage; }
    boolean usesGeminiHalo() { return isGeminiVoice() && geminiStyle == VoiceStyle.HALO; }

    String voiceDebug() {
        return "mode=" + previewMode + " style=" + voiceStyle() + " source=" + tempoSource + " turn=" + currentTurn
                + " status=" + voiceAudioStatus() + " output=" + voiceDeviceType()
                + " gemini=" + isGeminiVoice() + " origin=" + voiceOrigin
                + " tick=" + voiceTempo.tick(SystemClock.elapsedRealtime())
                + " stage=" + geminiStage() + " config=" + geminiStages.signal(SystemClock.elapsedRealtime())
                + " haloPatterns=" + haloPatterns;
    }

    QuotaProvider.Snapshot quotaSnapshot() {
        return quotaProvider.read();
    }

    void setAutoRotate(boolean enabled) {
        handler.post(() -> {
            autoRotate = enabled;
            preferences.edit().putBoolean("text_auto_rotate", enabled).apply();
            animationRunning = false;
            updateAnimationState();
        });
    }

    void setTextRotation(int quarter) {
        handler.post(() -> {
            if (!autoRotate || toyOwner == null || !featureEnabled) return;
            int next = Math.floorMod(quarter, 4);
            if (next == textRotation) return;
            textRotation = next;
            preferences.edit().putInt("text_rotation_quarter", next).apply();
            if (route == GlyphDisplayPolicy.Route.TOY
                    && displayedMode == ChatGptVoiceDetector.Mode.NONE) {
                animationRunning = false;
                updateAnimationState();
            }
        });
    }

    void retryTextRotation() {
        handler.post(() -> {
            rotationServiceRequested = false;
            updateAnimationState();
        });
    }

    private void updateRotationService(boolean sensing) {
        boolean wanted = quotaProvider.signedIn() && featureEnabled && autoRotate && toyOwner != null;
        if (!wanted) {
            if (rotationServiceRequested) context.stopService(new android.content.Intent(
                    context, Edition.orientation()));
            rotationServiceRequested = false;
            rotationSensingRequested = false;
        } else if (!rotationServiceRequested || rotationSensingRequested != sensing) {
            try {
                android.content.Intent intent = new android.content.Intent(context,
                        Edition.orientation()).putExtra("sensing", sensing);
                context.startForegroundService(intent);
                rotationServiceRequested = true;
                rotationSensingRequested = sensing;
            } catch (RuntimeException restricted) {
                rotationServiceRequested = false;
                preferences.edit().putString("rotation_status", "请打开 App 以启用熄屏自动旋转").apply();
            }
        }
    }

    void selectToy(Object owner) {
        handler.post(() -> {
            if (toyOwner != owner) clearFade();
            toyOwner = owner;
            preferences.edit().putBoolean("toy_selected", true)
                    .putString("last_toy_event", "BIND").apply();
            ensureInitialized();
            updateAnimationState();
        });
    }

    void unselectToy(Object owner) {
        handler.post(() -> {
            if (toyOwner != owner) return;
            clearFade();
            toyOwner = null;
            preferences.edit().putBoolean("toy_selected", false)
                    .putString("last_toy_event", "UNBIND").apply();
            updateAnimationState();
        });
    }

    void setToyAod(Object owner) {
        handler.post(() -> {
            if (toyOwner != owner) return;
            // Diagnostic only: user-requested activity animations keep playing in AOD.
            // No sticky pause flag, so waking never requires a system rebind.
            preferences.edit().putString("last_toy_event", "AOD").apply();
        });
    }

    void setNotificationMode(ChatGptVoiceDetector.Mode mode) {
        setNotificationMode(mode, VoiceTempo.State.UNKNOWN);
    }

    void setNotificationMode(ChatGptVoiceDetector.Mode mode, VoiceTempo.State turn) {
        setNotificationMode(mode, turn, null);
    }

    void setNotificationMode(ChatGptVoiceDetector.Mode mode, VoiceTempo.State turn, String liveSession) {
        setNotificationMode(mode, turn, liveSession, null,
                liveSession != null ? ChatGptVoiceDetector.CHATGPT_PACKAGE : null);
    }

    void setNotificationMode(ChatGptVoiceDetector.Mode mode, VoiceTempo.State turn,
                             String liveSession, MediaSession.Token token, String owner) {
        handler.post(() -> {
            notificationMode = safeMode(mode);
            notificationTurn = mode == ChatGptVoiceDetector.Mode.VOICE ? turn : VoiceTempo.State.UNKNOWN;
            String next = mode == ChatGptVoiceDetector.Mode.VOICE ? liveSession : null;
            if (!Objects.equals(next, voiceSession) || !Objects.equals(owner, voicePackage)) {
                voiceAudio.setActive(false);
                voiceMedia.bind(null, null);
                if (next != null && voiceSession != null) {
                    voiceTempo.reset(SystemClock.elapsedRealtime());
                    currentTurn = VoiceTempo.State.UNKNOWN;
                }
                voiceSession = next;
                voicePackage = next == null ? null : owner;
            }
            mediaToken = next == null ? null : token;
            preferences.edit().putString("notification_mode", notificationMode.name()).apply();
            ensureInitialized();
            updateAnimationState();
        });
    }

    void setAccessibilityMode(ChatGptVoiceDetector.Mode mode, VoiceTempo.State turn) {
        setAccessibilityMode(mode, turn, false);
    }

    void setAccessibilityMode(ChatGptVoiceDetector.Mode mode, VoiceTempo.State turn, boolean gemini) {
        handler.post(() -> {
            ChatGptVoiceDetector.Mode newMode = safeMode(mode);
            VoiceTempo.State next = !gemini && mode == ChatGptVoiceDetector.Mode.VOICE
                    ? turn : VoiceTempo.State.UNKNOWN;
            if (newMode == ChatGptVoiceDetector.Mode.NONE) {
                if (accessibilityMode == newMode) return;
                // The screen marker is invalid right away. Only the session gets a handoff delay.
                screenTurn = VoiceTempo.State.UNKNOWN;
                syncVoiceTurn(effectiveMode(), SystemClock.elapsedRealtime());
                if (!handler.hasCallbacks(clearAccessibilityModeRunnable))
                    handler.postDelayed(clearAccessibilityModeRunnable,
                            screenGemini ? PANEL_HANDOFF_DELAY_MS : FOREGROUND_HANDOFF_DELAY_MS);
                return;
            }
            handler.removeCallbacks(clearAccessibilityModeRunnable);
            if (accessibilityMode == newMode && screenTurn == next && screenGemini == gemini) return;
            screenGemini = gemini;
            screenTurn = next;
            accessibilityMode = newMode;
            preferences.edit()
                    .putString("accessibility_mode", accessibilityMode.name())
                    .remove("last_ui_diagnostic")
                    .apply();
            ensureInitialized();
            updateAnimationState();
        });
    }

    private ChatGptVoiceDetector.Mode safeMode(ChatGptVoiceDetector.Mode mode) {
        return mode == null ? ChatGptVoiceDetector.Mode.NONE : mode;
    }

    void testFor(ChatGptVoiceDetector.Mode mode, long durationMs) {
        testFor(mode, durationMs, VoiceTempo.State.UNKNOWN);
    }

    void testFor(ChatGptVoiceDetector.Mode mode, long durationMs, VoiceTempo.State simulation) {
        handler.post(() -> {
            testMode = mode;
            testTurn = simulation;
            testUntilElapsed = SystemClock.elapsedRealtime() + durationMs;
            ensureInitialized();
            updateAnimationState();
            handler.postDelayed(this::updateAnimationState, durationMs + 50L);
        });
    }

    void stopTest() {
        handler.post(() -> {
            testUntilElapsed = 0L;
            testTurn = VoiceTempo.State.UNKNOWN;
            testMode = ChatGptVoiceDetector.Mode.NONE;
            updateAnimationState();
        });
    }

    private void ensureInitialized() {
        if (initialized) return;
        initialized = true;
        try {
            manager.init(new GlyphMatrixManager.Callback() {
                @Override
                public void onServiceConnected(ComponentName componentName) {
                    handler.post(() -> {
                        handler.removeCallbacks(reconnectRunnable);
                        connected = true;
                        String device = currentDevice();
                        registered = device != null && manager.register(device);
                        preferences.edit()
                                .putBoolean("glyph_connected", connected)
                                .putBoolean("glyph_registered", registered)
                                .putString("glyph_device", device == null ? "不支持的设备" : device)
                                .apply();
                        updateAnimationState();
                    });
                }

                @Override
                public void onServiceDisconnected(ComponentName componentName) {
                    handler.post(() -> {
                        connected = false;
                        registered = false;
                        animationRunning = false;
                        clearFade();
                        stopVoiceAudio();
                        route = GlyphDisplayPolicy.Route.OFF;
                        displayedMode = ChatGptVoiceDetector.Mode.NONE;
                        handler.removeCallbacks(frameRunnable);
                        handler.removeCallbacks(quotaExpiredRunnable);
                        updateRotationService(false);
                        preferences.edit()
                                .putBoolean("glyph_connected", false)
                                .putBoolean("glyph_registered", false)
                                .putString("display_mode", "NONE")
                                .putString("display_route", "OFF")
                                .apply();
                        handler.removeCallbacks(reconnectRunnable);
                        handler.postDelayed(reconnectRunnable, 2_000L);
                    });
                }
            });
        } catch (RuntimeException error) {
            initialized = false;
            saveError("Glyph SDK 初始化失败: " + error.getMessage());
        }
    }

    private String currentDevice() {
        if (Common.is23112()) return Glyph.DEVICE_23112;
        if (Common.is25111p()) return Glyph.DEVICE_25111p;
        return null;
    }

    private ChatGptVoiceDetector.Mode effectiveMode() {
        if (!featureEnabled) return ChatGptVoiceDetector.Mode.NONE;
        if (SystemClock.elapsedRealtime() < testUntilElapsed) return testMode;
        return ChatGptVoiceDetector.activeMode(notificationMode, accessibilityMode);
    }

    private void onVoiceLevelChanged() {
        if (voiceAudio.status() == VoiceAudioMonitor.Status.PERMISSION) {
            voiceFollow = false;
            preferences.edit().putBoolean("voice_follow", false).apply();
            stopVoiceAudio();
            return;
        }
        syncVoiceTurn(effectiveMode(), SystemClock.elapsedRealtime());
    }

    private void stopVoiceAudio() {
        audioEligible = false;
        geminiStages.bind(VoiceOrigin.NONE);
        voiceMedia.bind(null, null);
        voiceAudio.setActive(false);
        syncVoiceTurn(effectiveMode(), SystemClock.elapsedRealtime());
    }

    private void onVoiceMediaChanged() {
        voiceAudio.setActive(audioEligible && voiceMedia.turn() == VoiceTempo.State.UNKNOWN
                        && notificationTurn == VoiceTempo.State.UNKNOWN,
                ChatGptVoiceDetector.isGeminiHost(voicePackage));
        syncVoiceTurn(effectiveMode(), SystemClock.elapsedRealtime());
    }

    private void syncVoiceTurn(ChatGptVoiceDetector.Mode mode, long now) {
        VoiceAudioMonitor.Status status = voiceAudio.status();
        VoiceTempo.State audio = voiceAudio.turn();
        // The panel establishes identity only. It is never itself a speech signal.
        VoiceTempo.State foreground = screenGemini || ChatGptVoiceDetector.isGeminiHost(voicePackage)
                ? VoiceTempo.State.UNKNOWN : screenTurn;
        boolean voice = mode == ChatGptVoiceDetector.Mode.VOICE;
        boolean blocked = status == VoiceAudioMonitor.Status.INTERFERENCE
                || status == VoiceAudioMonitor.Status.PERMISSION
                || status == VoiceAudioMonitor.Status.UNAVAILABLE;
        VoiceFollowPolicy.Source source = VoiceFollowPolicy.source(voice && now < testUntilElapsed,
                voice && audioEligible, blocked, voiceMedia.turn(), notificationTurn, foreground, audio);
        VoiceTempo.State turn = VoiceFollowPolicy.turn(source, testTurn, voiceMedia.turn(),
                notificationTurn, foreground, audio);
        if (usesGeminiHalo() && voice && voiceFollow) {
            geminiStages.update(now, turn);
            GeminiStage stage = geminiStage();
            if (stage == GeminiStage.ANSWERING) {
                if (turn != VoiceTempo.State.SPEAKING) source = VoiceFollowPolicy.Source.CONFIG;
                turn = VoiceTempo.State.SPEAKING;
            } else if (stage == GeminiStage.LISTENING || stage == GeminiStage.THINKING) {
                source = VoiceFollowPolicy.Source.CONFIG;
                turn = VoiceTempo.State.SILENT;
            }
        }
        if (turn != currentTurn) voiceTempo.setState(turn, now);
        currentTurn = turn;
        tempoSource = source;
    }

    private void updateAnimationState() {
        ChatGptVoiceDetector.Mode wantedMode = effectiveMode();
        long now = SystemClock.elapsedRealtime();
        VoiceOrigin nextOrigin = VoiceOrigin.select(wantedMode, now < testUntilElapsed,
                notificationMode, voicePackage, screenGemini);
        if (wantedMode == ChatGptVoiceDetector.Mode.VOICE && voiceOrigin != nextOrigin) {
            if (BuildConfig.DEBUG && nextOrigin.gemini) haloPatterns = 0;
            voiceTempo.reset(now);
            currentTurn = VoiceTempo.State.UNKNOWN;
        }
        voiceOrigin = nextOrigin;
        previewMode = wantedMode;
        quotaProvider.setObserved(featureEnabled
                && (toyOwner != null || wantedMode != ChatGptVoiceDetector.Mode.NONE));
        GlyphDisplayPolicy.Route wantedRoute = GlyphDisplayPolicy.route(featureEnabled && (quotaProvider.signedIn() || wantedMode != ChatGptVoiceDetector.Mode.NONE),
                toyOwner != null, alwaysRespond || testUntilElapsed > SystemClock.elapsedRealtime(), wantedMode != ChatGptVoiceDetector.Mode.NONE);
        boolean wanted = wantedRoute != GlyphDisplayPolicy.Route.OFF;
        // Keep the original route just long enough to dim its last submitted frame.
        // The observers stop immediately. A new owner, toggle or test always wins.
        boolean mayFinish = !wanted && featureEnabled && connected && registered
                && wantedMode == ChatGptVoiceDetector.Mode.NONE && haloFade.hasHalo()
                && (route == GlyphDisplayPolicy.Route.APP ? alwaysRespond && toyOwner == null
                    : route == GlyphDisplayPolicy.Route.TOY && toyOwner != null);
        if (mayFinish) {
            if (!fadingToOff) {
                fadingToOff = true;
                stopVoiceAudio();
                handler.removeCallbacks(frameRunnable);
                handler.post(frameRunnable);
            }
            return;
        }
        if (fadingToOff) {
            fadingToOff = false;
            animationRunning = false;
        }
        if (!wanted || wantedRoute != route || now < testUntilElapsed
                || nextOrigin == VoiceOrigin.CHATGPT) clearFade();
        updateRotationService(wantedRoute == GlyphDisplayPolicy.Route.TOY
                && wantedMode == ChatGptVoiceDetector.Mode.NONE && connected && registered);
        if (wanted && connected && registered) {
            if (!animationRunning || displayedMode != wantedMode || route != wantedRoute) {
                releaseDisplay(wantedRoute);
                animationRunning = true;
                route = wantedRoute;
                displayedMode = wantedMode;
                frameIndex = 0;
                handler.removeCallbacks(frameRunnable);
                handler.removeCallbacks(quotaExpiredRunnable);
                handler.post(frameRunnable);
                preferences.edit().putString("display_mode",
                                wantedMode == ChatGptVoiceDetector.Mode.NONE ? "QUOTA" : wantedMode.name())
                        .putString("display_route", route.name()).apply();
            }
        } else if (!wanted && route != GlyphDisplayPolicy.Route.OFF) {
            animationRunning = false;
            displayedMode = ChatGptVoiceDetector.Mode.NONE;
            handler.removeCallbacks(frameRunnable);
            handler.removeCallbacks(quotaExpiredRunnable);
            releaseDisplay(GlyphDisplayPolicy.Route.OFF);
            route = GlyphDisplayPolicy.Route.OFF;
            preferences.edit().putString("display_mode", "NONE")
                    .putString("display_route", "OFF").apply();
        }
        boolean renderVoice = animationRunning && connected && registered
                && displayedMode == ChatGptVoiceDetector.Mode.VOICE;
        geminiStages.bind(GeminiStage.eligible(voiceOrigin, geminiStyle, voiceFollow, renderVoice, wantedRoute)
                ? voiceOrigin : VoiceOrigin.NONE);
        audioEligible = VoiceFollowPolicy.eligible(featureEnabled, voiceFollow,
                voiceSession != null && notificationMode == ChatGptVoiceDetector.Mode.VOICE,
                now < testUntilElapsed, renderVoice, wantedRoute);
        voiceMedia.bind(audioEligible ? mediaToken : null, voicePackage);
        onVoiceMediaChanged();
    }

    private void releaseDisplay(GlyphDisplayPolicy.Route next) {
        try {
            if (route == GlyphDisplayPolicy.Route.APP && next != route) {
                manager.closeAppMatrix();
            }
            // Once unbound, the next Toy owns setMatrixFrame: never turn it off here.
            if (route == GlyphDisplayPolicy.Route.TOY && next == GlyphDisplayPolicy.Route.OFF
                    && toyOwner != null) {
                manager.setMatrixFrame(new int[Common.getDeviceMatrixLength()
                        * Common.getDeviceMatrixLength()]);
            }
        } catch (Exception error) {
            saveError("释放 Glyph 显示失败: " + error.getMessage());
        }
    }

    private void clearFade() {
        if (fadingToOff) {
            handler.removeCallbacks(frameRunnable);
            animationRunning = false;
        }
        fadingToOff = false;
        haloFade.reset();
        publishedFade = null;
    }

    GeminiFade.Frame haloPreview() { return publishedFade; }

    private void submit(int[] frame) throws Exception {
        if (route == GlyphDisplayPolicy.Route.TOY) manager.setMatrixFrame(GlyphBrightness.forToy(frame));
        else if (route == GlyphDisplayPolicy.Route.APP) manager.setAppMatrixFrame(frame);
    }

    private void finishHalo() {
        long now = SystemClock.elapsedRealtime();
        GeminiFade.Frame tail = haloFade.next(null, now);
        if (tail != null) {
            try {
                submit(tail.leds());
                publishedFade = tail;
                handler.postDelayed(frameRunnable, Math.max(8, VoiceFaceFrames.FRAME_MS
                        - (SystemClock.elapsedRealtime() - now)));
                return;
            } catch (Exception error) {
                saveError("淡出失败: " + error.getMessage());
            }
        }
        clearFade();
        updateAnimationState();
    }

    VoiceTempo.State voiceTurn() { return currentTurn; }
    int[] voiceFrame(int size, long now, boolean gemini) {
        if (gemini && usesGeminiHalo())
            return GeminiStageFrames.render(size, geminiStage(), voiceTempo.tick(now));
        return voiceTempo.render(voiceStyle(gemini), size, now, gemini);
    }
    long voiceTick(long now) { return voiceTempo.tick(now); }
    double voiceStrength(long now) { return voiceTempo.strength(now); }
    int voiceDelay(long now) { return voiceTempo.delay(now); }

    volatile ChatGptVoiceDetector.Mode previewMode = ChatGptVoiceDetector.Mode.NONE;
    int[] preview(ChatGptVoiceDetector.Mode m,int size,int i) {
        switch(m) {
            case VOICE:
                boolean gemini = isGeminiVoice();
                return voiceStyle(gemini).demo(size, i, gemini);
            case REMOTE_READY_REVIEW: return ReadyReviewFrames.render(size);
            case REMOTE_WORKING: return workingAnimationFrames.isAvailable()?workingAnimationFrames.render(size,i):HammeringFrames.render(size,i);
            case REMOTE_NEEDS_INPUT: return needsInputAnimationFrames.isAvailable()?needsInputAnimationFrames.render(size,i):RemoteControlFrames.render(size,i);
            default: return new int[size*size];
        }
    }
    long delay(ChatGptVoiceDetector.Mode m,int i) {
        if(m==ChatGptVoiceDetector.Mode.VOICE) return VoiceFaceFrames.FRAME_MS;
        if(m==ChatGptVoiceDetector.Mode.REMOTE_WORKING) return workingAnimationFrames.isAvailable()?workingAnimationFrames.durationMs(i):FALLBACK_WORKING_FRAME_DELAY_MS;
        if(m==ChatGptVoiceDetector.Mode.REMOTE_NEEDS_INPUT && needsInputAnimationFrames.isAvailable()) return needsInputAnimationFrames.durationMs(i);
        return FRAME_DELAY_MS;
    }
    private final Runnable frameRunnable = new Runnable() {
        @Override
        public void run() {
            ChatGptVoiceDetector.Mode wantedMode = effectiveMode();
            GlyphDisplayPolicy.Route wantedRoute = GlyphDisplayPolicy.route(featureEnabled && (quotaProvider.signedIn() || wantedMode != ChatGptVoiceDetector.Mode.NONE),
                    toyOwner != null, alwaysRespond || testUntilElapsed > SystemClock.elapsedRealtime(), wantedMode != ChatGptVoiceDetector.Mode.NONE);
            if (fadingToOff) {
                if (wantedRoute == GlyphDisplayPolicy.Route.OFF) finishHalo();
                else updateAnimationState();
                return;
            }
            if (!animationRunning || wantedRoute == GlyphDisplayPolicy.Route.OFF) {
                updateAnimationState();
                return;
            }
            if (wantedMode != displayedMode || wantedRoute != route) {
                updateAnimationState();
                return;
            }
            long started = SystemClock.elapsedRealtime();
            long targetDelay = FRAME_DELAY_MS;
            try {
                int size = Common.getDeviceMatrixLength();
                if (size != 25 && size != 13) {
                    saveError("无法识别 Glyph Matrix 尺寸: " + size);
                    animationRunning = false;
                    clearFade();
                    stopVoiceAudio();
                    return;
                }
                GeminiFade.Frame visible;
                int currentFrame = frameIndex++;
                if (displayedMode == ChatGptVoiceDetector.Mode.VOICE) {
                    // Check freshness before drawing so stale audio cannot keep the mouth open.
                    syncVoiceTurn(displayedMode, started);
                    currentFrame = (int) voiceTempo.tick(started);
                    visible = usesGeminiHalo()
                            ? haloFade.nextHalo(geminiStages.pose(), size, started)
                            : haloFade.next(new GeminiFade.Frame(voiceFrame(size, started, isGeminiVoice()), null), started);
                } else if (displayedMode == ChatGptVoiceDetector.Mode.NONE) {
                    QuotaProvider.Snapshot quota = quotaProvider.read();
                    long now = System.currentTimeMillis();
                    int[] quotaFrame = MatrixOrientation.rotate(QuotaFrames.render(size, quota, now), size,
                            autoRotate ? textRotation : 0);
                    visible = haloFade.next(new GeminiFade.Frame(quotaFrame, null), started);
                    long nextUpdate = QuotaFrames.nextUpdateAtMillis(quota, now);
                    if (nextUpdate > now) {
                        handler.removeCallbacks(quotaExpiredRunnable);
                        handler.postDelayed(quotaExpiredRunnable, nextUpdate - now);
                    }
                } else {
                    visible = haloFade.next(new GeminiFade.Frame(preview(displayedMode,size,currentFrame), null), started);
                    targetDelay = delay(displayedMode,currentFrame);
                }
                int[] frame = visible.leds();
                submit(frame);
                publishedFade = visible.stage != null || haloFade.moving() ? visible : null;
                if (BuildConfig.DEBUG && visible.stage != null && visible.opacity > 0)
                    haloPatterns |= 1 << visible.stage.ordinal();
                preferences.edit().putString("last_error", "").apply();
                // Debug-only, throttled playback evidence; no chat/account content.
                if (BuildConfig.DEBUG && !haloFade.moving()
                        && (frameIndex == 1 || started - lastFrameDiagnostic >= 1000L)) {
                    lastFrameDiagnostic = started;
                    preferences.edit().putInt("rendered_frame_index", currentFrame)
                            .putInt("rendered_frame_hash", java.util.Arrays.hashCode(frame))
                            .putString("rendered_mode", displayedMode.name())
                            .putLong("rendered_at_elapsed", started).apply();
                }
            } catch (Exception error) {
                saveError("显示动画失败: " + error.getMessage());
                animationRunning = false;
                clearFade();
                stopVoiceAudio();
                return;
            }
            if (haloFade.moving() && displayedMode != ChatGptVoiceDetector.Mode.VOICE) {
                // Static quota and Ready also need ticks until the incoming frame is fully lit.
                // Hold the task's first picture so the fade does not advance its animation at 25 fps.
                frameIndex = 0;
                handler.postDelayed(this, Math.max(8, VoiceFaceFrames.FRAME_MS
                        - (SystemClock.elapsedRealtime() - started)));
                return;
            }
            if (!ChatGptVoiceDetector.isAnimatedMode(displayedMode)) return;
            if (displayedMode == ChatGptVoiceDetector.Mode.VOICE) {
                int delay = voiceDelay(SystemClock.elapsedRealtime());
                handler.postDelayed(this, Math.max(8, delay));
                return;
            }
            long renderTime = SystemClock.elapsedRealtime() - started;
            handler.postDelayed(this, Math.max(16L, targetDelay - renderTime));
        }
    };

    private static final class JsonAnimationFrames {
        private final int[][] frames25;
        private final int[][] frames13;
        private final int[] durationsMs;
        private final String error;

        private JsonAnimationFrames(int[][] frames25, int[][] frames13,
                                    int[] durationsMs, String error) {
            this.frames25 = frames25;
            this.frames13 = frames13;
            this.durationsMs = durationsMs;
            this.error = error == null ? "" : error;
        }

        private static JsonAnimationFrames load(Context context, int rawResource,
                                                String sourceName) {
            try (InputStream stream = context.getResources().openRawResource(rawResource)) {
                String json = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                JSONObject root = new JSONObject(json);
                JSONArray sourceFrames = root.getJSONArray("frames");
                if (sourceFrames.length() == 0) throw new IllegalArgumentException("动画没有帧");

                int[][] fullFrames = new int[sourceFrames.length()][25 * 25];
                int[][] smallFrames = new int[sourceFrames.length()][13 * 13];
                int[] durations = new int[sourceFrames.length()];
                for (int frameIndex = 0; frameIndex < sourceFrames.length(); frameIndex++) {
                    JSONObject sourceFrame = sourceFrames.getJSONObject(frameIndex);
                    JSONArray packedPixels = sourceFrame.getJSONArray("p");
                    if (packedPixels.length() != 489) {
                        throw new IllegalArgumentException("第 " + frameIndex
                                + " 帧像素数不是 489");
                    }
                    int packedIndex = 0;
                    for (int y = 0; y < 25; y++) {
                        int active = GlyphGrid.width(25, y);
                        int startX = (25 - active) / 2;
                        for (int x = startX; x < startX + active; x++) {
                            fullFrames[frameIndex][y * 25 + x] = clampBrightness(
                                    packedPixels.getInt(packedIndex++));
                        }
                    }
                    smallFrames[frameIndex] = downsampleTo13(fullFrames[frameIndex]);
                    durations[frameIndex] = Math.max(16,
                            Math.min(1_000, sourceFrame.optInt("d", 40)));
                }
                return new JsonAnimationFrames(fullFrames, smallFrames, durations, "");
            } catch (Exception error) {
                return new JsonAnimationFrames(new int[0][], new int[0][], new int[0],
                        "读取 " + sourceName + " 失败: " + error.getMessage());
            }
        }

        private boolean isAvailable() {
            return frames25.length > 0;
        }

        private int[] render(int size, int frame) {
            int index = Math.floorMod(frame, frames25.length);
            return size == 13 ? frames13[index] : frames25[index];
        }

        private long durationMs(int frame) {
            return durationsMs[Math.floorMod(frame, durationsMs.length)];
        }

        private static int[] downsampleTo13(int[] source) {
            int[] result = new int[13 * 13];
            for (int y = 0; y < 13; y++) {
                int sourceY = y * 2;
                for (int x = 0; x < 13; x++) {
                    int sourceX = x * 2;
                    int brightest = 0;
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dx = -1; dx <= 1; dx++) {
                            int sx = sourceX + dx;
                            int sy = sourceY + dy;
                            if (sx >= 0 && sx < 25 && sy >= 0 && sy < 25) {
                                brightest = Math.max(brightest, source[sy * 25 + sx]);
                            }
                        }
                    }
                    result[y * 13 + x] = brightest;
                }
            }
            return result;
        }

        private static int clampBrightness(int value) {
            return Math.max(0, Math.min(255, value));
        }
    }

    private void saveError(String message) {
        Log.e(TAG, message);
        preferences.edit().putString("last_error", message).apply();
    }

    private static final class RemoteControlFrames {
        private static void dot(int[] data, int size, int x, int y, int radius, int brightness) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dx = -radius; dx <= radius; dx++) {
                    if (dx * dx + dy * dy <= radius * radius + 1) {
                        set(data, size, x + dx, y + dy, brightness);
                    }
                }
            }
        }

        private static void set(int[] data, int size, int x, int y, int brightness) {
            if (x >= 0 && x < size && y >= 0 && y < size) data[y * size + x] = brightness;
        }

        private static int[] render(int size, int frame) {
            int[] data = new int[size * size];
            int left = size == 25 ? 5 : 3;
            int right = size == 25 ? 19 : 9;
            int top = size == 25 ? 5 : 3;
            int bottom = size == 25 ? 14 : 7;
            int center = size / 2;

            // Computer display and stand.
            rectangle(data, size, left, top, right, bottom, DIM);
            line(data, size, center, bottom + 1, center, bottom + (size == 25 ? 3 : 2), BRIGHT);
            line(data, size, center - (size == 25 ? 3 : 1), bottom + (size == 25 ? 3 : 2),
                    center + (size == 25 ? 3 : 1), bottom + (size == 25 ? 3 : 2), BRIGHT);

            // Two counter-moving data packets inside the remote screen.
            int width = right - left - 2;
            int step = frame % (width * 2);
            int forward = step < width ? step : width * 2 - step;
            int backward = width - forward;
            int upperY = top + Math.max(1, (bottom - top) / 3);
            int lowerY = bottom - Math.max(1, (bottom - top) / 3);
            line(data, size, left + 2, upperY, right - 2, upperY, DIM);
            line(data, size, left + 2, lowerY, right - 2, lowerY, DIM);
            dot(data, size, left + 1 + forward, upperY, size == 25 ? 1 : 0, BRIGHT);
            dot(data, size, left + 1 + backward, lowerY, size == 25 ? 1 : 0, BRIGHT);

            // Connection indicator pulses in the middle of the screen.
            int pulse = (frame / 2) % 3;
            for (int i = 0; i <= pulse; i++) {
                set(data, size, center - i, (top + bottom) / 2, BRIGHT);
                set(data, size, center + i, (top + bottom) / 2, BRIGHT);
            }
            return data;
        }

        private static void rectangle(int[] data, int size, int left, int top, int right, int bottom, int brightness) {
            line(data, size, left, top, right, top, brightness);
            line(data, size, right, top, right, bottom, brightness);
            line(data, size, right, bottom, left, bottom, brightness);
            line(data, size, left, bottom, left, top, brightness);
        }

        private static void line(int[] data, int size, int x1, int y1, int x2, int y2, int brightness) {
            int dx = Integer.compare(x2, x1);
            int dy = Integer.compare(y2, y1);
            int x = x1;
            int y = y1;
            while (true) {
                set(data, size, x, y, brightness);
                if (x == x2 && y == y2) break;
                if (x != x2) x += dx;
                if (y != y2) y += dy;
            }
        }

    }

    private static final class HammeringFrames {
        // Hand-authored 5 FPS poses: anticipation, accelerating strike, impact,
        // then an eased rebound. Translation prevents the handle from looking pinned.
        private static final double[] ANGLES_DEGREES = {
                -50.0, -54.0, -48.0, -40.0, -30.0, -20.0, -25.0, -34.0, -43.0, -49.0
        };
        private static final double[] PIVOT_X_25 = {
                3.5, 3.3, 3.8, 4.3, 4.8, 5.2, 5.0, 4.6, 4.1, 3.7
        };
        private static final double[] PIVOT_Y_25 = {
                18.0, 17.7, 18.0, 18.4, 18.8, 19.0, 18.8, 18.5, 18.2, 18.0
        };
        private static final int[] NAIL_DROP_25 = {0, 0, 0, 0, 0, 0, 2, 4, 3, 1};

        private static int[] render(int size, int frame) {
            int[] data = new int[size * size];
            boolean large = size == 25;
            int pose = frame % ANGLES_DEGREES.length;
            double scale = large ? 1.0 : 0.5;
            double angle = Math.toRadians(ANGLES_DEGREES[pose]);
            double pivotX = large ? PIVOT_X_25[pose] : PIVOT_X_25[pose] * scale + 0.8;
            double pivotY = large ? PIVOT_Y_25[pose] : PIVOT_Y_25[pose] * scale + 0.7;
            double handleLength = large ? 13.5 : 6.75;
            double ux = Math.cos(angle);
            double uy = Math.sin(angle);
            double px = -uy;
            double py = ux;
            double headX = pivotX + ux * handleLength;
            double headY = pivotY + uy * handleLength;

            // Draw the nail behind the hammer. It starts sinking one frame after impact,
            // travels beyond the active lower edge, then springs back for the next loop.
            int nailX = large ? 19 : 10;
            int nailTop = (large ? 18 : 9) + (int) Math.round(NAIL_DROP_25[pose] * scale);
            drawNail(data, size, nailX, nailTop, large);

            // Rounded wooden handle. Both ends translate during the whole motion.
            thickLine(data, size, pivotX, pivotY, headX, headY, large ? 1 : 0, 175);
            RemoteControlFrames.dot(data, size, (int) Math.round(pivotX),
                    (int) Math.round(pivotY), large ? 1 : 0, 210);

            // Clean T-shaped head reads better than small claw details on a dot matrix:
            // a compact bright body plus a slightly wider striking face.
            fillLocalBox(data, size, headX, headY, ux, uy, px, py,
                    -3.0 * scale, 2.5 * scale, -1.45 * scale, 1.45 * scale, BRIGHT);
            fillLocalBox(data, size, headX, headY, ux, uy, px, py,
                    2.4 * scale, 4.1 * scale, -1.9 * scale, 1.9 * scale, 220);

            // Small, asymmetric contact flash—enough to read without obscuring the head.
            if (pose == 5) {
                RemoteControlFrames.set(data, size, nailX - (large ? 3 : 2), nailTop - 1, BRIGHT);
                RemoteControlFrames.set(data, size, nailX + (large ? 3 : 2), nailTop - 1, BRIGHT);
                RemoteControlFrames.set(data, size, nailX + 1, nailTop - (large ? 3 : 2), BRIGHT);
            }
            return data;
        }

        private static void drawNail(int[] data, int size, int x, int top, boolean large) {
            int capHalf = large ? 2 : 1;
            RemoteControlFrames.line(data, size, x - capHalf, top, x + capHalf, top, BRIGHT);
            RemoteControlFrames.line(data, size, x, top + 1, x, top + (large ? 4 : 2), 175);
            if (large) {
                RemoteControlFrames.set(data, size, x - 1, top + 3, DIM);
                RemoteControlFrames.set(data, size, x + 1, top + 3, DIM);
            }
        }

        private static void fillLocalBox(int[] data, int size, double originX, double originY,
                                         double ux, double uy, double px, double py,
                                         double headMin, double headMax,
                                         double handleMin, double handleMax, int brightness) {
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    double rx = x - originX;
                    double ry = y - originY;
                    double alongHead = rx * px + ry * py;
                    double alongHandle = rx * ux + ry * uy;
                    if (alongHead >= headMin && alongHead <= headMax
                            && alongHandle >= handleMin && alongHandle <= handleMax) {
                        RemoteControlFrames.set(data, size, x, y, brightness);
                    }
                }
            }
        }

        private static void thickLine(int[] data, int size, double x1, double y1,
                                      double x2, double y2, int radius, int brightness) {
            int steps = Math.max(1, (int) Math.ceil(Math.hypot(x2 - x1, y2 - y1) * 2.0));
            for (int i = 0; i <= steps; i++) {
                double t = i / (double) steps;
                int x = (int) Math.round(x1 + (x2 - x1) * t);
                int y = (int) Math.round(y1 + (y2 - y1) * t);
                RemoteControlFrames.dot(data, size, x, y, radius, brightness);
            }
        }
    }

    private static final class ReadyReviewFrames {
        private static int[] render(int size) {
            int[] data = new int[size * size];
            if (size == 25) {
                drawWord(data, size, "CODEX", 6);
                drawWord(data, size, "READY", 14);
            } else {
                // A static boxed check: the closest readable dot-matrix equivalent of ☑️.
                RemoteControlFrames.rectangle(data, size, 2, 2, 10, 10, BRIGHT);
                RemoteControlFrames.line(data, size, 4, 6, 6, 8, BRIGHT);
                RemoteControlFrames.line(data, size, 6, 8, 10, 4, BRIGHT);
            }
            return data;
        }

        private static void drawWord(int[] data, int size, String word, int top) {
            int glyphWidth = 3;
            int spacing = 1;
            int wordWidth = word.length() * glyphWidth + (word.length() - 1) * spacing;
            int left = (size - wordWidth) / 2;
            for (int index = 0; index < word.length(); index++) {
                String[] glyph = glyph(word.charAt(index));
                int glyphLeft = left + index * (glyphWidth + spacing);
                for (int y = 0; y < glyph.length; y++) {
                    for (int x = 0; x < glyph[y].length(); x++) {
                        if (glyph[y].charAt(x) == '1') {
                            RemoteControlFrames.set(data, size, glyphLeft + x, top + y, BRIGHT);
                        }
                    }
                }
            }
        }

        private static String[] glyph(char letter) {
            switch (letter) {
                case 'A': return new String[]{"010", "101", "111", "101", "101"};
                case 'C': return new String[]{"111", "100", "100", "100", "111"};
                case 'D': return new String[]{"110", "101", "101", "101", "110"};
                case 'E': return new String[]{"111", "100", "110", "100", "111"};
                case 'O': return new String[]{"111", "101", "101", "101", "111"};
                case 'R': return new String[]{"110", "101", "110", "101", "101"};
                case 'X': return new String[]{"101", "101", "010", "101", "101"};
                case 'Y': return new String[]{"101", "101", "010", "010", "010"};
                default: return new String[]{"000", "000", "000", "000", "000"};
            }
        }
    }
}

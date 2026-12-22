package com.codex.chatgptglyph;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import java.util.List;

import static com.codex.chatgptglyph.GeminiStage.Signal;

/** Observes anonymous Android configuration flags only during an enabled Gemini display.
 * No AudioRecord, Visualizer, app identities, audio focus request, or content capture. */
final class GeminiStageMonitor {
    private final Context context;
    private final GeminiStage.Tracker tracker = new GeminiStage.Tracker();
    private volatile Session current;

    GeminiStageMonitor(Context context) { this.context = context.getApplicationContext(); }

    GeminiStage.Pose pose() { return tracker.pose(); }

    void bind(VoiceOrigin origin) {
        Session old = current;
        if (old != null && old.origin == origin) return;
        if (old == null && !origin.gemini) return;
        current = null;
        tracker.reset(SystemClock.elapsedRealtime());
        if (old != null) old.handler.post(old::close);
        if (origin.gemini) {
            Session next = new Session(origin);
            current = next;
            next.handler.post(next::open);
        }
    }

    Signal signal(long now) {
        Session s = current;
        if (s == null || now - s.sampledAt > 2500) return Signal.UNAVAILABLE;
        return s.result;
    }

    void update(long now, VoiceTempo.State confirmed) {
        if (current == null) return;
        Signal s = signal(now);
        // A dedicated Live speech marker is authoritative. An empty notification is not.
        if (confirmed == VoiceTempo.State.SPEAKING) s = Signal.OUTPUT;
        tracker.accept(s, now);
    }

    static boolean assistant(int usage, int content) {
        return usage == AudioAttributes.USAGE_ASSISTANT &&
                (content == AudioAttributes.CONTENT_TYPE_SPEECH || content == AudioAttributes.CONTENT_TYPE_UNKNOWN);
    }

    private final class Session {
        final VoiceOrigin origin;
        final Handler handler;
        volatile Signal result = Signal.UNAVAILABLE;
        volatile long sampledAt;
        private AudioManager audio;
        private boolean inputBound, outputBound;
        private final Runnable snapshot = this::read;
        private final AudioManager.AudioRecordingCallback inputs = new AudioManager.AudioRecordingCallback() {
            @Override public void onRecordingConfigChanged(List<AudioRecordingConfiguration> configs) {
                refresh();
            }
        };
        private final AudioManager.AudioPlaybackCallback outputs = new AudioManager.AudioPlaybackCallback() {
            @Override public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configs) {
                refresh();
            }
        };

        Session(VoiceOrigin owner) {
            origin = owner;
            HandlerThread thread = new HandlerThread("GeminiState");
            thread.start();
            handler = new Handler(thread.getLooper());
        }

        void open() {
            if (current != this) return;
            audio = context.getSystemService(AudioManager.class);
            if (audio == null) return;
            try {
                audio.registerAudioRecordingCallback(inputs, handler);
                inputBound = true;
            } catch (RuntimeException ignored) { /* Try the public snapshot instead. */ }
            try {
                audio.registerAudioPlaybackCallback(outputs, handler);
                outputBound = true;
            } catch (RuntimeException ignored) { /* Try the public snapshot instead. */ }
            read();
        }

        private void refresh() {
            if (current != this) return;
            handler.removeCallbacks(snapshot);
            handler.post(snapshot);
        }

        private void read() {
            if (current != this) return;
            handler.removeCallbacks(snapshot);
            int recognition = 0, otherInputs = 0, assistants = 0, others = 0;
            boolean canReadInput = true;
            try {
                for (AudioRecordingConfiguration c : audio.getActiveRecordingConfigurations()) {
                    if (c.isClientSilenced()) continue;
                    if (c.getClientAudioSource() == MediaRecorder.AudioSource.VOICE_RECOGNITION)
                        recognition++;
                    else otherInputs++;
                }
            } catch (RuntimeException unavailable) {
                canReadInput = false;
            }
            try {
                for (AudioPlaybackConfiguration c : audio.getActivePlaybackConfigurations()) {
                    AudioAttributes attrs = c.getAudioAttributes();
                    if (attrs != null && assistant(attrs.getUsage(), attrs.getContentType())) assistants++;
                    else others++;
                }
                result = !canReadInput && assistants == 0 ? Signal.UNAVAILABLE
                        : GeminiStage.classify(recognition, otherInputs, assistants, others);
            } catch (RuntimeException unavailable) {
                result = Signal.UNAVAILABLE;
            }
            sampledAt = SystemClock.elapsedRealtime();
            // Reconcile missed events. Never poll from the frame loop.
            if (current == this) handler.postDelayed(snapshot, inputBound && outputBound ? 1500 : 450);
        }

        void close() {
            handler.removeCallbacks(snapshot);
            try { if (inputBound) audio.unregisterAudioRecordingCallback(inputs); }
            catch (RuntimeException ignored) { /* Audio service restarted. */ }
            try { if (outputBound) audio.unregisterAudioPlaybackCallback(outputs); }
            catch (RuntimeException ignored) { /* Audio service restarted. */ }
            handler.getLooper().quitSafely();
        }
    }
}

package com.codex.chatgptglyph;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.audiofx.Visualizer;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import java.util.List;

import static com.codex.chatgptglyph.VoiceFollowPolicy.Playback;
import static com.codex.chatgptglyph.VoiceTempo.State;

/**
 * One optional, process-local output meter. Its owner is the live, system-bound
 * notification session. The renderer never waits on Android audio services.
 * No input source, waveform callback, audio focus or recording is used.
 */
final class VoiceAudioMonitor {
    enum Status { OFF, WAITING, STARTING, MEASURING, INTERFERENCE, NO_SIGNAL, UNAVAILABLE, PERMISSION }
    private static final int EMPTY = Integer.MIN_VALUE;
    private static final int POLL_MS = 50;
    private static final long STALE_MS = 500;
    private final Context context;
    private final Handler renderer;
    private final Runnable changed;
    private Handler worker;
    private volatile Session current;

    VoiceAudioMonitor(Context context, Handler renderer, Runnable changed) {
        this.context = context.getApplicationContext();
        this.renderer = renderer;
        this.changed = changed;
    }

    static boolean allowed(Context context) {
        return context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    // Called only on the render queue. A worker is reused across closely spaced rebinds.
    void setActive(boolean active) {
        setActive(active, false);
    }

    void setActive(boolean active, boolean gemini) {
        if (active && current != null && current.gemini != gemini) setActive(false);
        if (active == (current != null)) return;
        if (active) {
            renderer.removeCallbacks(retire);
            if (worker == null) {
                HandlerThread thread = new HandlerThread("VoiceOutputLevel");
                thread.start();
                worker = new Handler(thread.getLooper());
            }
            Session next = new Session(worker, gemini);
            current = next;
            worker.post(next::attach);
        } else {
            Session previous = current;
            current = null; // Invalidate pending callbacks before queuing native cleanup.
            worker.post(previous::close);
            renderer.postDelayed(retire, 5000);
        }
    }

    private final Runnable retire = () -> {
        if (current == null && worker != null) {
            worker.getLooper().quitSafely();
            worker = null;
        }
    };

    Status status() {
        Session s = current;
        if (s == null) return Status.WAITING;
        return s.status == Status.MEASURING && !s.fresh() ? Status.NO_SIGNAL : s.status;
    }

    State turn() {
        Session s = current;
        return s != null && s.status == Status.MEASURING && s.fresh() ? s.turn : State.UNKNOWN;
    }

    int deviceType() {
        Session s = current;
        return s == null ? AudioDeviceInfo.TYPE_UNKNOWN : s.device;
    }

    int rmsMb() {
        Session s = current;
        return s != null && s.fresh() ? s.rms : EMPTY;
    }

    int thresholdMb() {
        Session s = current;
        return s != null && s.fresh() ? s.threshold : EMPTY;
    }

    static boolean matchesUsage(boolean gemini, int usage, int content) {
        return gemini ? usage == AudioAttributes.USAGE_ASSISTANT && content == AudioAttributes.CONTENT_TYPE_SPEECH
                : usage == AudioAttributes.USAGE_VOICE_COMMUNICATION;
    }

    private final class Session {
        final Handler queue;
        final boolean gemini;
        final VoiceLevelDetector detector = new VoiceLevelDetector();
        final Visualizer.MeasurementPeakRms level = new Visualizer.MeasurementPeakRms();
        volatile Status status = Status.STARTING;
        volatile State turn = State.UNKNOWN;
        volatile int device = AudioDeviceInfo.TYPE_UNKNOWN;
        volatile int threshold = EMPTY, rms = EMPTY;
        volatile long lastReading;
        private AudioManager audio;
        private Visualizer meter;
        private boolean ownsEffect, watchingPlayback, watchingDevice, watchingMode;
        // Null until the first playback snapshot on this route. NONE is a known idle path.
        private Playback playback;
        private int retries;
        private long started, checked;
        private final Runnable openTask = this::open;
        private final Runnable enableTask = this::enableMeasurements;
        private final Runnable sampleTask = this::sample;
        private final Runnable checkTask = this::checkPlayback;
        private final AudioManager.AudioPlaybackCallback players = new AudioManager.AudioPlaybackCallback() {
            @Override public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configs) {
                if (current == Session.this) applyPlayback(playbackOf(configs));
            }
        };
        private final AudioManager.OnCommunicationDeviceChangedListener devices = ignored -> reroute();
        private final AudioManager.OnModeChangedListener modes = ignored -> reroute();

        Session(Handler worker, boolean gemini) { queue = worker; this.gemini = gemini; }
        boolean fresh() {
            return lastReading > 0 && SystemClock.elapsedRealtime() - lastReading <= STALE_MS;
        }

        private void publish(Status next, State value) {
            if (next == status && turn == value) return;
            turn = value;
            status = next;
            renderer.post(() -> { if (current == this) changed.run(); });
        }

        void attach() {
            if (current != this) return;
            if (!allowed(context)) { publish(Status.PERMISSION, State.UNKNOWN); return; }
            try {
                audio = context.getSystemService(AudioManager.class);
                audio.registerAudioPlaybackCallback(players, queue);
                watchingPlayback = true;
                audio.addOnCommunicationDeviceChangedListener(queue::post, devices);
                watchingDevice = true;
                audio.addOnModeChangedListener(queue::post, modes);
                watchingMode = true;
                reroute();
            } catch (RuntimeException | LinkageError unavailable) {
                close();
                publish(Status.UNAVAILABLE, State.UNKNOWN);
            }
        }

        // Public callbacks are anonymized. Never try to recover IDs or attribute an arbitrary mix.
        private Playback playbackOf(List<AudioPlaybackConfiguration> configs) {
            int voices = 0, other = 0;
            if (configs != null) for (AudioPlaybackConfiguration config : configs) {
                AudioAttributes attrs = config.getAudioAttributes();
                if (attrs != null && matchesUsage(gemini, attrs.getUsage(), attrs.getContentType()))
                    voices++;
                else other++;
            }
            return VoiceFollowPolicy.playback(voices, other);
        }

        private void reroute() {
            if (current != this || audio == null) return;
            releaseMeter();
            playback = null;
            retries = 0;
            publish(Status.STARTING, State.UNKNOWN);
            checkPlayback();
        }

        private void checkPlayback() {
            if (current != this || audio == null) return;
            queue.removeCallbacks(checkTask);
            if (!allowed(context)) {
                close();
                publish(Status.PERMISSION, State.UNKNOWN);
                return;
            }
            try {
                AudioDeviceInfo selected = audio.getCommunicationDevice();
                device = selected == null ? AudioDeviceInfo.TYPE_UNKNOWN : selected.getType();
                applyPlayback(playbackOf(audio.getActivePlaybackConfigurations()));
            } catch (RuntimeException unavailable) {
                releaseMeter();
                playback = null;
                publish(Status.UNAVAILABLE, State.UNKNOWN);
            }
            // Callback is primary. Refresh infrequently in case the audio service was restarted.
            queue.postDelayed(checkTask, 2000);
        }

        private void applyPlayback(Playback next) {
            if (current != this || audio == null) return;
            if (next == playback) return;
            releaseMeter();
            playback = next;
            retries = 0;
            if (next != Playback.ISOLATED) {
                publish(next == Playback.INTERFERENCE ? Status.INTERFERENCE : Status.NO_SIGNAL, State.UNKNOWN);
                return;
            }
            // Let previously mixed audio drain before starting a new measurement window.
            publish(Status.STARTING, State.UNKNOWN);
            queue.postDelayed(openTask, 240);
        }

        private void open() {
            if (current != this || playback != Playback.ISOLATED) return;
            if (!allowed(context)) { close(); publish(Status.PERMISSION, State.UNKNOWN); return; }
            try {
                meter = new Visualizer(0);
                if (meter.getEnabled() || meter.setEnabled(true) != Visualizer.SUCCESS) {
                    // Do not disable another visualizer that already owns a running effect.
                    failure();
                    return;
                }
                ownsEffect = true;
                queue.postDelayed(enableTask, 125);
            } catch (RuntimeException | LinkageError unavailable) { failure(); }
        }

        private void enableMeasurements() {
            if (current != this || meter == null) return;
            try {
                if (meter.setMeasurementMode(Visualizer.MEASUREMENT_MODE_PEAK_RMS) != Visualizer.SUCCESS
                        || !meter.getEnabled()
                        || meter.getMeasurementMode() != Visualizer.MEASUREMENT_MODE_PEAK_RMS) {
                    failure();
                    return;
                }
                started = checked = SystemClock.elapsedRealtime();
                sample();
            } catch (RuntimeException | LinkageError unavailable) { failure(); }
        }

        private void sample() {
            if (current != this || meter == null) return;
            try {
                long now = SystemClock.elapsedRealtime();
                if (now - checked >= 500) {
                    checked = now;
                    if (!allowed(context)) { close(); publish(Status.PERMISSION, State.UNKNOWN); return; }
                    if (!meter.getEnabled() || meter.getMeasurementMode() != Visualizer.MEASUREMENT_MODE_PEAK_RMS) {
                        failure();
                        return;
                    }
                }
                if (meter.getMeasurementPeakRms(level) != Visualizer.SUCCESS
                        || level.mRms < -12000 || level.mRms > 1200 || level.mPeak < level.mRms - 3) {
                    failure();
                    return;
                }
                if (now - started > 2000) retries = 0;
                State result = detector.sample(now, level.mRms);
                rms = level.mRms;
                threshold = detector.thresholdMb();
                lastReading = now;
                publish(result != State.UNKNOWN ? Status.MEASURING
                        : now - started > 3000 ? Status.NO_SIGNAL : Status.STARTING, result);
                queue.postDelayed(sampleTask, POLL_MS);
            } catch (RuntimeException | LinkageError unavailable) { failure(); }
        }

        private void failure() {
            releaseMeter();
            publish(Status.UNAVAILABLE, State.UNKNOWN);
            if (current == this && retries < 3) {
                queue.postDelayed(openTask, 1000L << retries++);
            }
        }

        private void releaseMeter() {
            queue.removeCallbacks(openTask);
            queue.removeCallbacks(enableTask);
            queue.removeCallbacks(sampleTask);
            detector.reset();
            rms = threshold = EMPTY;
            lastReading = 0;
            if (meter != null) {
                try { if (ownsEffect) meter.setEnabled(false); } catch (RuntimeException | LinkageError ignored) {}
                try { meter.release(); } catch (RuntimeException | LinkageError ignored) {}
                meter = null;
                ownsEffect = false;
            }
        }

        void close() {
            queue.removeCallbacks(checkTask);
            releaseMeter();
            if (audio == null) return;
            try { if (watchingPlayback) audio.unregisterAudioPlaybackCallback(players); }
            catch (RuntimeException ignored) {}
            try { if (watchingDevice) audio.removeOnCommunicationDeviceChangedListener(devices); }
            catch (RuntimeException ignored) {}
            try { if (watchingMode) audio.removeOnModeChangedListener(modes); }
            catch (RuntimeException ignored) {}
            audio = null;
        }
    }
}

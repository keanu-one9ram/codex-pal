package com.codex.chatgptglyph;

import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;

import static com.codex.chatgptglyph.VoiceTempo.State;
import static com.codex.chatgptglyph.VoiceTempo.State.UNKNOWN;

/** Renderer-thread observer for the media session in the current live Voice notification only. */
final class VoiceMediaMonitor {
    private final Context context;
    private final Handler renderer;
    private final Runnable changed;
    private Observer current;
    private State turn = UNKNOWN;

    VoiceMediaMonitor(Context context, Handler renderer, Runnable changed) {
        this.context = context;
        this.renderer = renderer;
        this.changed = changed;
    }

    State turn() { return turn; }

    void bind(MediaSession.Token token, String owner) {
        if (current != null && current.controller.getSessionToken().equals(token)
                && current.controller.getPackageName().equals(owner)) return;
        clear();
        if (token == null || owner == null) return;
        try {
            MediaController controller = new MediaController(context, token);
            if (!owner.equals(controller.getPackageName())) return;
            current = new Observer(controller);
            controller.registerCallback(current, renderer);
            turn = current.read();
        } catch (RuntimeException unavailable) {
            clear();
        }
    }

    private void clear() {
        Observer previous = current;
        current = null;
        turn = UNKNOWN;
        if (previous != null) {
            try { previous.controller.unregisterCallback(previous); }
            catch (RuntimeException ignored) { /* Session has already gone away. */ }
        }
    }

    private final class Observer extends MediaController.Callback {
        final MediaController controller;
        Observer(MediaController controller) { this.controller = controller; }

        State read() {
            // PLAYING spans the entire conversation, including silent turns.
            PlaybackState playback = controller.getPlaybackState();
            if (playback == null || playback.getState() != PlaybackState.STATE_PLAYING) return UNKNOWN;
            return VoiceTurnSignals.fromMedia(controller.getMetadata());
        }

        private void refresh() {
            if (current != this) return;
            State next;
            try { next = read(); }
            catch (RuntimeException unavailable) { next = UNKNOWN; }
            if (turn == next) return;
            turn = next;
            changed.run();
        }

        @Override public void onMetadataChanged(MediaMetadata metadata) { refresh(); }
        @Override public void onPlaybackStateChanged(PlaybackState playback) { refresh(); }
        @Override public void onSessionDestroyed() {
            if (current != this) return;
            clear();
            changed.run();
        }
    }
}

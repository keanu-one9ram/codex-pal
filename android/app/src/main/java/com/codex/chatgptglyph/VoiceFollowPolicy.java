package com.codex.chatgptglyph;

import static com.codex.chatgptglyph.VoiceTempo.State;
import static com.codex.chatgptglyph.VoiceTempo.State.UNKNOWN;

/** Session policy is independent of the audio API so a missing meter never gates Voice itself. */
final class VoiceFollowPolicy {
    enum Source { OFF, TEST, MEDIA, MARKER, AUDIO, CONFIG, UNKNOWN }

    static boolean eligible(boolean enabled, boolean consent, boolean liveNotification,
                            boolean testing, boolean rendering, GlyphDisplayPolicy.Route route) {
        return enabled && consent && liveNotification && !testing && rendering
                && route != GlyphDisplayPolicy.Route.OFF;
    }

    // Only a single isolated communication player is suitable for interpreting the mixed level.
    enum Playback { NONE, ISOLATED, INTERFERENCE }
    static Playback playback(int communicationTracks, int otherTracks) {
        if (otherTracks > 0 || communicationTracks > 1) return Playback.INTERFERENCE;
        return communicationTracks == 1 ? Playback.ISOLATED : Playback.NONE;
    }

    static Source source(boolean testing, boolean optedIn, boolean blocked, State media, State notification,
                         State screen, State audio) {
        if (testing) return Source.TEST;
        if (!optedIn) return Source.OFF;
        if (media != UNKNOWN) return Source.MEDIA;
        if (notification != UNKNOWN && screen != UNKNOWN && notification != screen)
            return Source.UNKNOWN;
        if (notification != UNKNOWN || screen != UNKNOWN) return Source.MARKER;
        if (blocked) return Source.UNKNOWN;
        return audio != UNKNOWN ? Source.AUDIO : Source.UNKNOWN;
    }

    static State turn(Source source, State test, State media, State notification, State screen, State audio) {
        return switch (source) {
            case TEST -> test;
            case MEDIA -> media;
            case MARKER -> notification != UNKNOWN ? notification : screen;
            case AUDIO -> audio;
            case OFF, CONFIG, UNKNOWN -> UNKNOWN;
        };
    }
}

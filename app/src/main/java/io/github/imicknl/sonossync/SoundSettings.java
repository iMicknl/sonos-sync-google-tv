package io.github.imicknl.sonossync;

import java.util.ArrayList;
import java.util.List;

/** The sound settings shown in the panel, plus which row has focus. No Android types: unit-tested. */
final class SoundSettings {
    enum Row {
        VOLUME("Volume", 0),
        NIGHT("Night Sound", 1),
        SPEECH("Speech Enhancement", 1),
        BASS("Bass", 2),
        TREBLE("Treble", 2),
        LOUDNESS("Loudness", 2);

        final String label;
        /** The panel draws a divider between groups. */
        final int group;

        Row(String label, int group) {
            this.label = label;
            this.group = group;
        }
    }

    static final int TONE_MIN = -10;
    static final int TONE_MAX = 10;

    /** Night Sound and Speech Enhancement exist only on home theater speakers. */
    final boolean homeTheater;
    boolean night;
    boolean speech;
    boolean loudness;
    int bass;
    int treble;
    // -1 until known.
    int volume = -1;
    boolean muted;
    Row focus;

    SoundSettings(boolean homeTheater) {
        this.homeTheater = homeTheater;
        // Night Sound is what gets changed most, so it's two presses away: audio button, OK.
        focus = homeTheater ? Row.NIGHT : Row.VOLUME;
    }

    List<Row> rows() {
        List<Row> rows = new ArrayList<>();
        for (Row row : Row.values()) {
            if (homeTheater || (row != Row.NIGHT && row != Row.SPEECH)) rows.add(row);
        }
        return rows;
    }

    void move(int delta) {
        List<Row> rows = rows();
        int i = Math.max(0, Math.min(rows.size() - 1, rows.indexOf(focus) + delta));
        focus = rows.get(i);
    }

    /**
     * Applies OK (direction 0) or Left/Right (-1/+1) to the focused row. Returns the row that changed, or
     * null when nothing did (OK on a slider, a slider already at its end), so no request is sent.
     */
    Row press(int direction) {
        switch (focus) {
            case VOLUME:
                // Volume and mute go through the service's volume path (coalescing, optimistic display).
                return focus;
            case NIGHT:
                night = !night;
                return focus;
            case SPEECH:
                speech = !speech;
                return focus;
            case LOUDNESS:
                loudness = !loudness;
                return focus;
            case BASS: {
                int next = step(bass, direction);
                if (next == bass) return null;
                bass = next;
                return focus;
            }
            case TREBLE: {
                int next = step(treble, direction);
                if (next == treble) return null;
                treble = next;
                return focus;
            }
            default:
                return null;
        }
    }

    private static int step(int value, int direction) {
        return Math.max(TONE_MIN, Math.min(TONE_MAX, value + Integer.signum(direction)));
    }
}

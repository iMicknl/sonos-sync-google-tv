package io.github.imicknl.sonossync;

import android.view.KeyEvent;

import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns WindowManager's key log lines into presses and releases. "interceptKeyTq" is logged once per real
 * key event as it is queued, but without saying whether it is a press or a release, so presses are told
 * apart by alternation and resynced on the dispatch line of each release. No Android calls: unit-tested.
 */
final class KeyLogParser {
    interface Listener {
        void onKey(int keyCode, boolean down);
    }

    private static final Pattern QUEUED = Pattern.compile("interceptKeyTq keycode=(\\d+) ");
    private static final Pattern RELEASED = Pattern.compile("interceptKeyTi keyCode=(\\d+) down=false");

    private final Listener listener;
    private final boolean[] held = new boolean[4];

    KeyLogParser(Listener listener) {
        this.listener = listener;
    }

    void feed(String line) {
        if (!line.contains("interceptKey")) return;
        Matcher m = QUEUED.matcher(line);
        if (m.find()) {
            int keyCode = Integer.parseInt(m.group(1));
            int slot = slot(keyCode);
            if (slot < 0) return;
            held[slot] = !held[slot];
            listener.onKey(keyCode, held[slot]);
            return;
        }
        m = RELEASED.matcher(line);
        if (m.find()) {
            int keyCode = Integer.parseInt(m.group(1));
            int slot = slot(keyCode);
            // The release is always queued before it is dispatched; still "held" here means we were out of step.
            if (slot >= 0 && held[slot]) {
                held[slot] = false;
                listener.onKey(keyCode, false);
            }
        }
    }

    /** After a logcat restart, when lines may have been missed. */
    void reset() {
        Arrays.fill(held, false);
    }

    private static int slot(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_VOLUME_UP: return 0;
            case KeyEvent.KEYCODE_VOLUME_DOWN: return 1;
            case KeyEvent.KEYCODE_VOLUME_MUTE: return 2;
            case XiaomiTv.KEYCODE_AUDIO: return 3;
            default: return -1;
        }
    }
}

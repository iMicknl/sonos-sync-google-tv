package io.github.imicknl.sonossync;

import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.Locale;

/**
 * Follows WindowManager's key log for the remote's volume and audio buttons. Xiaomi-specific: stock
 * Android only writes these lines in debug builds.
 *
 * On this firmware the volume keys are consumed before any app or accessibility filter sees them. The
 * resulting AudioService requests are unusable: Xiaomi re-dispatches each press about 150 ms late, sometimes
 * twice, and a held key never repeats. WindowManager does log every real key event as it is queued,
 * immediately and exactly once (see KeyLogParser).
 * Needs READ_LOGS (granted over adb); without it logcat silently returns only this app's own lines.
 */
final class XiaomiKeyLogWatcher extends Thread {
    interface Listener {
        /** Called on the watcher thread. */
        void onVolumeKey(int keyCode, boolean down);
    }

    private static final long RESTART_DELAY_MS = 1000;

    private final KeyLogParser parser;
    private volatile Process logcat;
    private volatile boolean stopped;

    XiaomiKeyLogWatcher(Listener listener) {
        super("XiaomiKeyLogWatcher");
        parser = new KeyLogParser(listener::onVolumeKey);
    }

    @Override
    public void run() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);
        while (!stopped) {
            // -T with the current time skips the backlog, so old presses are not replayed after a restart.
            String since = String.format(Locale.ROOT, "%.3f", System.currentTimeMillis() / 1000.0);
            try {
                logcat = new ProcessBuilder("logcat", "-v", "epoch", "-T", since, "-s", "WindowManager:D")
                        .redirectErrorStream(true)
                        .start();
                BufferedReader lines = new BufferedReader(new InputStreamReader(logcat.getInputStream()));
                String line;
                while ((line = lines.readLine()) != null) parser.feed(line);
            } catch (IOException e) {
                if (!stopped) Log.w(SonosSyncService.TAG, "logcat failed", e);
            } finally {
                Process p = logcat;
                if (p != null) p.destroy();
            }
            if (!stopped) {
                Log.w(SonosSyncService.TAG, "logcat ended, restarting");
                parser.reset();
                SystemClock.sleep(RESTART_DELAY_MS);
            }
        }
    }

    void shutdown() {
        stopped = true;
        Process p = logcat;
        if (p != null) p.destroy();
    }
}

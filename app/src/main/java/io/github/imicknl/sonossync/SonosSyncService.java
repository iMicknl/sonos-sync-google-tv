package io.github.imicknl.sonossync;

import android.Manifest;
import android.accessibilityservice.AccessibilityService;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.UnaryOperator;

/**
 * Sends the remote's volume buttons to a Sonos speaker while the TV outputs S/PDIF, shows the resulting
 * volume on screen, and opens a sound settings panel on the remote's audio button.
 *
 * Presses are read from the system log (see XiaomiKeyLogWatcher) because Xiaomi's firmware consumes the keys
 * before any app sees them. The accessibility binding keeps the process alive from boot on and permits the
 * overlays; the service requests no events and filters no keys.
 */
public class SonosSyncService extends AccessibilityService implements XiaomiKeyLogWatcher.Listener {
    static final String TAG = "SonosSync";
    static final String PREFS = "config";
    private static final long LOCATE_INTERVAL_MS = 30_000;
    // Held this long, the audio button opens the speaker list instead of the sound panel.
    private static final long LONG_PRESS_MS = 800;
    private static final long ROOMS_REUSE_MS = 10_000;
    private static final int STEP = 2;
    // Past this the cached volume may be outdated (Sonos app, other remotes), so wait for the speaker's answer.
    private static final long STALE_MS = 10_000;
    // The firmware gives held volume keys no repeats, so the bridge makes its own.
    private static final long REPEAT_DELAY_MS = 450;
    private static final long REPEAT_INTERVAL_MS = 120;
    // Guards against a release the log never showed: the volume must not keep running.
    private static final long MAX_HOLD_MS = 6000;
    private static final long SLOW_REPLY_MS = 300;
    // After a failure, presses within this window warn at once instead of after another timeout.
    private static final long FAILURE_MEMORY_MS = 30_000;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private XiaomiKeyLogWatcher watcher;
    private VolumeOverlay overlay;
    private SoundPanel panel;
    private boolean panelLoading;
    // Bumped when the speaker list takes over, so a panel still loading doesn't replace it when it arrives.
    private int panelRequest;
    private final AudioKeyGesture audioKey = new AudioKeyGesture();
    private final Runnable audioHeld = () -> onAudioAction(audioKey.holdElapsed());
    private final Runnable slowPanel = () -> {
        if (panelLoading) overlay.showMessage("Connecting to " + speakerName() + "…");
    };

    // Main-thread state. volume is optimistic while a burst of presses is in flight; -1 = unknown.
    private int volume = -1;
    private boolean muted;
    private long knownAt;
    // Held keys repeat faster than the Sonos answers; steps queued meanwhile are sent as one request.
    private int queuedSteps;
    private boolean unmuteQueued;
    private boolean sending;
    private int heldDirection;
    private long heldSince;
    private long failedAt;
    private volatile boolean destroyed;
    // Worker thread only.
    private long locatedAt;
    private String locatedFor;
    private List<SonosLocator.Player> lastRooms;
    private long lastRoomsAt;
    private final Runnable repeat = this::repeatHeldKey;
    private final Runnable slowReply = () -> {
        if (sending && !panel.isShowing()) overlay.showMessage("Connecting to " + speakerName() + "…");
    };

    @Override
    protected void onServiceConnected() {
        overlay = new VolumeOverlay(this);
        panel = new SoundPanel(this, new SoundPanel.Listener() {
            @Override
            public void onChange(SoundSettings.Row row, SoundSettings now) {
                applySound(row, now);
            }

            @Override
            public void onVolume(int direction) {
                if (direction == 0) toggleMute();
                else step(direction);
            }

            @Override
            public void onOpenPicker() {
                searchSpeakers();
            }

            @Override
            public void onPick(SonosLocator.Player player) {
                pickSpeaker(player);
            }
        });
        if (checkSelfPermission(Manifest.permission.READ_LOGS) != PackageManager.PERMISSION_GRANTED) {
            Log.e(TAG, "READ_LOGS not granted: adb shell pm grant " + getPackageName() + " "
                    + Manifest.permission.READ_LOGS);
            overlay.showWarning("SonosSync needs READ_LOGS");
            return;
        }
        watcher = new XiaomiKeyLogWatcher(this);
        watcher.start();
        worker.execute(this::refresh);
        Log.i(TAG, "connected");
    }

    @Override
    public void onVolumeKey(int keyCode, boolean down) {
        // Releases always go through, so a repeat can't outlive a switch to the TV speakers.
        if (down && !routedToSonos()) return;
        Log.d(TAG, "key " + keyCode + (down ? " down" : " up"));
        ui(() -> handleKey(keyCode, down));
    }

    private boolean routedToSonos() {
        return XiaomiTv.outputsSpdif(getContentResolver());
    }

    private void handleKey(int keyCode, boolean down) {
        if (keyCode == XiaomiTv.KEYCODE_AUDIO) {
            main.removeCallbacks(audioHeld);
            if (down) {
                onAudioAction(audioKey.down());
                main.postDelayed(audioHeld, LONG_PRESS_MS);
            } else {
                onAudioAction(audioKey.up());
            }
            return;
        }
        if (keyCode == KeyEvent.KEYCODE_VOLUME_MUTE) {
            if (down) toggleMute();
            return;
        }
        int direction = keyCode == KeyEvent.KEYCODE_VOLUME_UP
                ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER;
        if (!down) {
            if (heldDirection == direction) stopRepeat();
            return;
        }
        stopRepeat();
        heldDirection = direction;
        heldSince = SystemClock.elapsedRealtime();
        main.postDelayed(repeat, REPEAT_DELAY_MS);
        step(direction);
    }

    private void onAudioAction(AudioKeyGesture.Action action) {
        if (action == AudioKeyGesture.Action.PANEL) toggleSoundPanel();
        else if (action == AudioKeyGesture.Action.SPEAKERS) openSpeakerList();
    }

    private void repeatHeldKey() {
        if (heldDirection == 0) return;
        if (SystemClock.elapsedRealtime() - heldSince > MAX_HOLD_MS) {
            stopRepeat();
            return;
        }
        step(heldDirection);
        main.postDelayed(repeat, REPEAT_INTERVAL_MS);
    }

    private void stopRepeat() {
        heldDirection = 0;
        main.removeCallbacks(repeat);
    }

    private boolean isFresh() {
        return volume >= 0 && SystemClock.elapsedRealtime() - knownAt < STALE_MS;
    }

    private void toggleMute() {
        if (!isFresh()) {
            worker.execute(this::toggleMuteFromSpeaker);
            return;
        }
        muted = !muted;
        showVolume(volume, muted);
        boolean target = muted;
        worker.execute(() -> sendMute(target));
    }

    private void step(int direction) {
        boolean fresh = isFresh();
        queuedSteps += direction;
        // Like the TV's own volume, any volume press ends a mute.
        if (muted) {
            muted = false;
            unmuteQueued = true;
        }
        if (fresh) {
            volume = Math.max(0, Math.min(100, volume + direction * STEP));
            showVolume(volume, false);
        } else if (failedAt != 0 && SystemClock.elapsedRealtime() - failedAt < FAILURE_MEMORY_MS
                && !panel.isPicking()) {
            panel.hide();
            overlay.showWarning(speakerName() + " not reachable");
        }
        flush();
    }

    private void flush() {
        if (sending || (queuedSteps == 0 && !unmuteQueued)) return;
        int steps = queuedSteps;
        boolean unmute = unmuteQueued;
        // An unknown mute state would make the overlay lie, so ask once per burst after an idle period.
        boolean askMute = SystemClock.elapsedRealtime() - knownAt >= STALE_MS;
        queuedSteps = 0;
        unmuteQueued = false;
        sending = true;
        main.postDelayed(slowReply, SLOW_REPLY_MS);
        worker.execute(() -> {
            try {
                try {
                    send(steps, unmute, askMute);
                } catch (IOException e) {
                    if (!relocate()) throw e;
                    send(steps, unmute, askMute);
                }
            } catch (IOException e) {
                ui(() -> onFailed(e));
            }
        });
    }

    private void send(int steps, boolean unmute, boolean askMute) throws IOException {
        SonosClient sonos = sonos();
        if (unmute) sonos.setMute(false);
        int newVolume = steps != 0 ? sonos.changeVolume(steps * STEP) : sonos.getVolume();
        Boolean nowMuted = askMute && !unmute ? sonos.isMuted() : null;
        ui(() -> onSent(newVolume, nowMuted));
    }

    /** Worker thread. True when the speaker turned up at a different IP, which is then saved. */
    private boolean relocate() {
        long now = SystemClock.elapsedRealtime();
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        Map<String, String> saved = readPrefs(prefs);
        // A new choice (ConfigReceiver, the speaker list) searches at once instead of waiting out the interval.
        if (locatedAt != 0 && now - locatedAt < LOCATE_INTERVAL_MS && searchKey(saved).equals(locatedFor)) {
            return false;
        }
        locatedAt = now;
        locatedFor = searchKey(saved);
        String current = saved.get(SpeakerChoice.HOST);
        List<SonosLocator.Player> rooms;
        try {
            rooms = SonosLocator.discover();
        } catch (IOException e) {
            Log.w(TAG, "speaker search failed", e);
            rooms = Collections.emptyList();
        }
        lastRooms = rooms;
        lastRoomsAt = SystemClock.elapsedRealtime();
        // Nothing at all answered: most likely Wi-Fi isn't up yet after boot, so the next press searches again.
        if (rooms.isEmpty()) locatedAt = 0;
        String models = SpeakerChoice.searchModels(saved);
        SonosLocator.Player found = SonosLocator.pick(rooms, saved.get(SpeakerChoice.UDN),
                saved.get(SpeakerChoice.ROOM), models == null ? null : models.split(","));
        Log.i(TAG, "speaker search found " + (found == null ? "nothing" : found.host + " " + found.udn)
                + " (configured " + current + ")");
        if (found == null) return false;
        boolean[] applied = {false};
        Map<String, String> next = updatePrefs(prefs, latest -> {
            // A choice made during the 1.5 s search wins over its result.
            if (!searchKey(latest).equals(searchKey(saved))) return latest;
            applied[0] = true;
            return SpeakerChoice.found(latest, found);
        });
        if (!applied[0]) return false;
        // Saving the device ID is not a new choice.
        locatedFor = searchKey(next);
        return !found.host.equals(current);
    }

    private static String searchKey(Map<String, String> prefs) {
        return prefs.get(SpeakerChoice.UDN) + "|" + prefs.get(SpeakerChoice.ROOM) + "|"
                + prefs.get(SpeakerChoice.MODEL);
    }

    static Map<String, String> readPrefs(SharedPreferences prefs) {
        Map<String, String> map = new HashMap<>();
        for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
            if (e.getValue() instanceof String) map.put(e.getKey(), (String) e.getValue());
        }
        return map;
    }

    /**
     * Reads, changes and writes the speaker settings as one step. The worker (searches) and the main thread
     * (ConfigReceiver, the speaker list) both write them, and each write replaces the whole set.
     */
    static synchronized Map<String, String> updatePrefs(SharedPreferences prefs,
            UnaryOperator<Map<String, String>> change) {
        Map<String, String> next = change.apply(readPrefs(prefs));
        SharedPreferences.Editor edit = prefs.edit().clear();
        for (Map.Entry<String, String> e : next.entrySet()) edit.putString(e.getKey(), e.getValue());
        edit.apply();
        return next;
    }

    /** Runs on the main thread, unless the service has been destroyed meanwhile. */
    private void ui(Runnable r) {
        main.post(() -> {
            if (!destroyed) r.run();
        });
    }

    private void onSent(int newVolume, Boolean nowMuted) {
        sending = false;
        failedAt = 0;
        main.removeCallbacks(slowReply);
        knownAt = SystemClock.elapsedRealtime();
        if (nowMuted != null) muted = nowMuted;
        // With more presses queued the optimistic value is already ahead of this answer.
        if (queuedSteps == 0) {
            volume = newVolume;
            showVolume(volume, muted);
        }
        flush();
    }

    private void onFailed(IOException e) {
        Log.w(TAG, "Sonos unreachable", e);
        sending = false;
        main.removeCallbacks(slowReply);
        queuedSteps = 0;
        unmuteQueued = false;
        volume = -1;
        if (unchosen()) {
            // First run, and the search couldn't decide: ask. Not a failure, so presses don't warn instead.
            openSpeakerList();
            return;
        }
        failedAt = SystemClock.elapsedRealtime();
        // The list may be open precisely because this speaker is gone; don't close it under the user.
        if (panel.isPicking()) return;
        panel.hide();
        overlay.showWarning(speakerName() + " not reachable");
    }

    private boolean unchosen() {
        return SpeakerChoice.unchosen(readPrefs(getSharedPreferences(PREFS, MODE_PRIVATE)));
    }

    /** First run, or a long press of the audio button. Repeated presses keep the list's search running. */
    private void openSpeakerList() {
        if (panel.isPicking()) return;
        panelRequest++;
        panelLoading = false;
        main.removeCallbacks(slowPanel);
        overlay.hideNow();
        panel.showPicker(getSharedPreferences(PREFS, MODE_PRIVATE).getString(SpeakerChoice.UDN, null));
    }

    private void refresh() {
        try {
            SonosClient sonos = sonos();
            int v = sonos.getVolume();
            boolean m = sonos.isMuted();
            saveDeviceId();
            ui(() -> {
                if (sending || queuedSteps != 0) return;
                volume = v;
                muted = m;
                knownAt = SystemClock.elapsedRealtime();
            });
        } catch (IOException e) {
            Log.w(TAG, "Sonos not reachable at startup", e);
            relocate();
        }
    }

    /**
     * Worker thread. A host set with --es host gets its device ID while the speaker answers, so a later IP
     * change finds this same speaker instead of searching by model.
     */
    private void saveDeviceId() {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        Map<String, String> saved = readPrefs(prefs);
        String host = saved.get(SpeakerChoice.HOST);
        if (host == null || saved.containsKey(SpeakerChoice.UDN)) return;
        try {
            SonosLocator.Player p = SonosLocator.parseDescription(host, SonosClient.description(host));
            if (p.udn == null) return;
            updatePrefs(prefs, latest -> host.equals(latest.get(SpeakerChoice.HOST))
                    && !latest.containsKey(SpeakerChoice.UDN) ? SpeakerChoice.found(latest, p) : latest);
            Log.i(TAG, "saved device ID " + p.udn + " for " + host);
        } catch (IOException e) {
            Log.w(TAG, "device description not readable", e);
        }
    }

    private void toggleMuteFromSpeaker() {
        try {
            SonosClient sonos = sonos();
            boolean target = !sonos.isMuted();
            sonos.setMute(target);
            int v = sonos.getVolume();
            ui(() -> {
                muted = target;
                volume = v;
                knownAt = SystemClock.elapsedRealtime();
                showVolume(v, target);
            });
        } catch (IOException e) {
            ui(() -> onFailed(e));
        }
    }

    private void sendMute(boolean target) {
        try {
            sonos().setMute(target);
        } catch (IOException e) {
            ui(() -> onFailed(e));
        }
    }

    /**
     * While the sound panel is open its volume row shows the level; the pill would sit on top of the panel.
     * The speaker list has no volume row, so there the pill shows it.
     */
    private void showVolume(int v, boolean m) {
        if (panel.isShowing() && !panel.isPicking()) panel.showVolume(v, m);
        else overlay.showVolume(v, m);
    }

    private void toggleSoundPanel() {
        if (panel.isShowing()) {
            panel.hide();
            return;
        }
        loadPanel();
    }

    /** Reads the speaker's settings and shows them; on first run without a speaker, opens the speaker list. */
    private void loadPanel() {
        if (panelLoading) return;
        panelLoading = true;
        int request = ++panelRequest;
        main.postDelayed(slowPanel, SLOW_REPLY_MS);
        worker.execute(() -> {
            try {
                SoundSettings settings;
                try {
                    settings = sonos().readSound();
                } catch (IOException e) {
                    if (!relocate()) throw e;
                    settings = sonos().readSound();
                }
                SoundSettings loaded = settings;
                String title = SpeakerChoice.title(readPrefs(getSharedPreferences(PREFS, MODE_PRIVATE)));
                ui(() -> {
                    if (request != panelRequest) return;
                    panelLoading = false;
                    main.removeCallbacks(slowPanel);
                    overlay.hideNow();
                    // A fresh reading: lets the panel's volume row step optimistically like the pill does.
                    if (!sending && queuedSteps == 0) {
                        volume = loaded.volume;
                        muted = loaded.muted;
                        knownAt = SystemClock.elapsedRealtime();
                    }
                    panel.show(loaded, title);
                });
            } catch (IOException e) {
                ui(() -> {
                    if (request != panelRequest) return;
                    panelLoading = false;
                    main.removeCallbacks(slowPanel);
                    if (unchosen()) openSpeakerList();
                    else onSoundFailed(e);
                });
            }
        });
    }

    /** For the speaker list, which shows the result. */
    private void searchSpeakers() {
        worker.execute(() -> {
            List<SonosLocator.Player> found = lastRooms;
            // On first run the list opens right after relocate() searched; its result saves another 1.5 s.
            if (found == null || SystemClock.elapsedRealtime() - lastRoomsAt > ROOMS_REUSE_MS) {
                try {
                    found = SonosLocator.discover();
                } catch (IOException e) {
                    Log.w(TAG, "speaker list search failed", e);
                    found = Collections.emptyList();
                }
            }
            List<SonosLocator.Player> result = found;
            ui(() -> panel.showPlayers(result));
        });
    }

    /** Main thread. Volume and mute now belong to another speaker, so they are read again. */
    private void pickSpeaker(SonosLocator.Player player) {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        updatePrefs(prefs, latest -> SpeakerChoice.picked(latest, player));
        Log.i(TAG, "picked " + player.room + " (" + player.udn + " at " + player.host + ")");
        volume = -1;
        muted = false;
        knownAt = 0;
        failedAt = 0;
        queuedSteps = 0;
        unmuteQueued = false;
        loadPanel();
    }

    /** Main thread, from the panel. The worker is serial, so quick slider steps arrive in order. */
    private void applySound(SoundSettings.Row row, SoundSettings now) {
        boolean night = now.night, speech = now.speech, loudness = now.loudness;
        int bass = now.bass, treble = now.treble;
        worker.execute(() -> {
            try {
                SonosClient sonos = sonos();
                switch (row) {
                    case NIGHT: sonos.setEq("NightMode", night ? 1 : 0); break;
                    case SPEECH: sonos.setEq("DialogLevel", speech ? 1 : 0); break;
                    case BASS: sonos.setBass(bass); break;
                    case TREBLE: sonos.setTreble(treble); break;
                    case LOUDNESS: sonos.setLoudness(loudness); break;
                }
            } catch (IOException e) {
                ui(() -> onSoundFailed(e));
            }
        });
    }

    private void onSoundFailed(IOException e) {
        Log.w(TAG, "sound settings failed", e);
        panel.hide();
        failedAt = SystemClock.elapsedRealtime();
        overlay.showWarning(speakerName() + " not reachable");
    }

    /** Throws until the speaker has been found once; the callers then run the speaker search. */
    private SonosClient sonos() throws IOException {
        String host = getSharedPreferences(PREFS, MODE_PRIVATE).getString(SpeakerChoice.HOST, null);
        if (host == null) throw new IOException("no speaker found yet");
        return new SonosClient(host);
    }

    /** "Sonos Playbase" once found, "Sonos" before. */
    private String speakerName() {
        String name = getSharedPreferences(PREFS, MODE_PRIVATE).getString(SpeakerChoice.NAME, null);
        return name == null ? "Sonos" : "Sonos " + name;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        // Worker results and key presses still in flight must not touch the overlays or the stopped worker.
        destroyed = true;
        main.removeCallbacksAndMessages(null);
        if (watcher != null) watcher.shutdown();
        worker.shutdownNow();
        if (panel != null) panel.hide();
        if (overlay != null) overlay.remove();
        super.onDestroy();
    }
}

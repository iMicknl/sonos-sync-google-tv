package io.github.imicknl.sonossync;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

import java.util.Map;

/**
 * Picks the speaker without the remote. Normally not needed: the first run uses the only soundbar, or asks,
 * and a long press of the audio button changes it. A room, model or host skips that first-run question;
 * reset brings it back.
 * adb shell am broadcast -n io.github.imicknl.sonossync/.ConfigReceiver --es room "Living Room"
 *   extras: room (Sonos room name), model (comma-separated model numbers, e.g. S11), host (fixed IP),
 *   reset (--ez reset true: back to first-run setup). See SpeakerChoice for how they combine.
 * Guarded by the DUMP permission in the manifest, which adb shell holds and normal apps don't.
 */
public class ConfigReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        SharedPreferences prefs = context.getSharedPreferences(SonosSyncService.PREFS, Context.MODE_PRIVATE);
        Map<String, String> next = SonosSyncService.updatePrefs(prefs, current -> SpeakerChoice.apply(current,
                intent.getStringExtra("room"), intent.getStringExtra("model"), intent.getStringExtra("host"),
                intent.getBooleanExtra("reset", false)));
        Log.i(SonosSyncService.TAG, "config now " + next);
    }
}

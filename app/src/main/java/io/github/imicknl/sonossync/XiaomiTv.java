package io.github.imicknl.sonossync;

import android.content.ContentResolver;
import android.provider.Settings;

/** Facts about Xiaomi's Google TV firmware (seen on MiTV-MOOR2, build RTM5.220609.003). */
final class XiaomiTv {
    // Xiaomi's key layout maps the remote's audio button (Linux KEY_AUDIO, HID 0x0C/0x1B7) to 350, which has
    // no SDK name and no other use in the firmware.
    static final int KEYCODE_AUDIO = 350;

    // Xiaomi's audio settings store the chosen output here; 6 = S/PDIF (seen in TvSettings logs).
    private static final String OUTPUT_SETTING = "sound_output_device";
    private static final String OUTPUT_SPDIF = "6";

    private XiaomiTv() {
    }

    /** True on S/PDIF, and on firmware without the setting, where the user installed this on purpose. */
    static boolean outputsSpdif(ContentResolver resolver) {
        String output = Settings.Global.getString(resolver, OUTPUT_SETTING);
        return output == null || OUTPUT_SPDIF.equals(output);
    }
}

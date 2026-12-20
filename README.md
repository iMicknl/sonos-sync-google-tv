# SonosSync for Google TV

Use your TV remote's volume buttons for a Sonos soundbar that is connected over **optical (S/PDIF)**, with an
on-screen volume bar and a quick sound panel for **Night Sound** and **Speech Enhancement**.

SonosSync runs on the TV, catches the remote's buttons and talks to the speaker over your local network.
There's no cloud, no account and no extra hardware.

## Why this app exists

With an optical connection, nothing else can turn the Sonos up from the TV remote:

- **The remote can't be learned.** Sonos soundbars can learn a TV remote, but only an infrared (IR) one.
  Xiaomi's Google TV remote, like most Google TV remotes, uses Bluetooth (RF), so the Sonos never sees its
  buttons.
- **Optical is a one-way cable.** It carries sound and nothing else, so the TV can't tell the Sonos about
  volume, and the Sonos can't tell the TV. HDMI ARC/eARC has a control channel for this; optical doesn't.
- **The TV gives apps no callback for the volume buttons.** On optical output, Xiaomi's firmware keeps the
  volume buttons to itself and only changes a TV volume that the optical output ignores. No app is told
  about the press, which is why SonosSync reads the presses from the system log instead.

> [!IMPORTANT]
> Tested on a Xiaomi TV (MiTV-MOOR2, Google TV / Android 11). Other Google TV and Android TV
> devices aren't supported yet, because the way it catches buttons relies on Xiaomi's firmware. See
> [What is Xiaomi-specific](#what-is-xiaomi-specific).

![The sound panel over the home screen, opened with the remote's audio button](docs/sound-panel.png)

## Features

- **Volume buttons control the Sonos.** One step (±2) per press and repeat while held. The speaker confirms
  the new volume within about 10–30 ms of the press. See [Latency](#latency).
- **Volume bar** in the top-right corner, shown on top of any app, including Netflix.

  <img src="docs/volume-bar.png" alt="Volume bar in the top-right corner" width="640">

- **Sound panel** on the remote's audio button (screenshot above): Volume, Night Sound, Speech
  Enhancement, Bass, Treble and Loudness. Focus starts on Night Sound, so it's two presses away.
  - Up/down moves between rows, OK toggles, and left/right changes a value. OK on Volume mutes.
  - Night Sound and Speech Enhancement only appear for home theater speakers, such as a Playbar, Beam or Ray.
  - Back or the audio button closes the panel. It also closes by itself after 8 seconds.
- **Sets itself up.** With one soundbar on your network, SonosSync uses it without asking. With several,
  or none, the first button press shows a list of your Sonos rooms to pick from once. Hold the audio button
  to change it later. The speaker is remembered by its Sonos device ID, which contains its MAC address, so
  SonosSync finds the same speaker again when its IP address changes.

  <img src="docs/speaker-list.png" alt="Speaker list, opened by holding the audio button" width="640">
- **Clear feedback when the speaker is gone:** "Connecting to Sonos Playbase…" appears after 0.3 s, and
  "Sonos Playbase not reachable" appears after 0.8 s.

  <img src="docs/not-reachable.png" alt="Warning when the speaker does not answer" width="640">

- **Only acts on optical output.** When the TV plays through its own speakers, the remote works as usual.
- **Small:** a 36 KB APK, about 24 MB of RAM and well under 1% CPU. It runs as one accessibility service
  plus a `logcat` child process, with no background service or scheduled jobs. See
  [Resource use](#resource-use).

## Resource use

Measured with an earlier build (29 KB APK, before speaker setup was added) on the MiTV-MOOR2 (4 cores, 1.8 GB
RAM), 10–20 minutes after a cold boot, with the volume bar and sound panel used at least once.

| | Use | How it was measured |
|---|---|---|
| **Storage** | 29 KB APK; 144 KB installed, including compiled code; 104 KB data, of which 60 KB is cache | `dumpsys diskstats` |
| **RAM** | 23.4 MB PSS for the app, of which 11.8 MB is private and 3.8 MB is graphics for the overlays. 0.6 MB PSS for its `logcat` process. Together that's about 1.3% of the TV's RAM. | `dumpsys meminfo` |
| **CPU, idle** | 0 s in 5 minutes for the app itself. About 0.5% of one core for `logcat`, plus an estimated 0.5% for the system's log daemon (`logd`). In total that's about 1% of one core, or 0.25% of the whole CPU. | `/proc/<pid>/stat` over 5 minutes |

For comparison, Xiaomi's stock home screen (`launcherx` plus `coreservices`) uses about 150 MB of RAM on the
same TV.

The idle CPU goes to reading the system log. This firmware writes about 190 log lines per second, and
`logcat` has to read each one to find the few volume-key lines. The app thread that handles those lines
only wakes up for a key press.

To check it on your own TV:

```sh
adb shell dumpsys meminfo io.github.imicknl.sonossync
adb shell ps -A -o PID,PPID,RSS,TIME,NAME | grep -E 'sonossync|logcat'
```

## Latency

From a button press to the speaker confirming the new volume:

| Step | Time |
|---|---|
| Remote button press reaches SonosSync (via the log) | 1–9 ms |
| `SetRelativeVolume` request to the Playbase over Wi-Fi | 10 ms median (7–37 ms) |
| First press after 10 s or more of no presses: the mute state is also read | about 10 ms more |

If SonosSync already knows the volume (from a press in the last 10 seconds), the bar shows the new value at
the press itself and corrects it to the speaker's answer. Otherwise it waits for the answer. When you hold a
button it repeats every 120 ms, after 450 ms. Steps that pile up while a request is in flight are sent
together as one request, so a slow network doesn't make the volume lag behind.

The request times are from 16 requests made with the app's own HTTP client, run on the TV. The TV and
Playbase were both on Wi-Fi, 1–2 ms ping apart. The very first request after the app starts takes longer
(about 150 ms in the test), but the app does one at startup to read the volume. These times stop at the
speaker's reply. When the Playbase actually changes how loud it plays is up to Sonos and wasn't measured.

## What is Xiaomi-specific

| Part | On Xiaomi | On other Google TVs |
|------|-----------|---------------------|
| Catching the volume buttons | The firmware (`MitvAudioService`) consumes volume keys before any app or accessibility service sees them. SonosSync reads WindowManager's `interceptKeyTq` debug lines from the system log instead (`XiaomiKeyLogWatcher`). That's why it needs `READ_LOGS`. | Those log lines don't exist on release builds. An accessibility key filter should work instead, and would need no `READ_LOGS`. Not built yet. |
| Knowing the TV outputs optical | Reads Xiaomi's `Settings.Global` key `sound_output_device` (`6` = S/PDIF) (`XiaomiTv`). | Needs a manual switch or Android's audio routing. Not built yet. |
| Audio button | Xiaomi's remote sends `KEY_AUDIO`, which its key layout maps to keycode 350. Nothing else uses it. | Remotes differ. This would need a configurable button. |
| Volume step | On S/PDIF, the firmware ignores volume changes and the TV volume stays fixed. | Probably the same, depending on the device. |

Everything else is generic: the Sonos control (local UPnP `RenderingControl` on port 1400), discovery, the
overlays and the panel.

Tested on: Xiaomi MiTV-MOOR2 (`venom`), firmware `RTM5.220609.003.2674`, with a Sonos Playbase on S2.
If you have another Google TV and want to help, please open an issue.

## Install

You need a computer with [ADB](https://developer.android.com/tools/adb) and *Network debugging* (or USB
debugging) enabled on the TV.

```sh
# 1. Build it (JDK 17+ and Android SDK 34), or download app-release.apk from Releases
./gradlew assembleRelease

# 2. Install and grant the log permission (once; it survives reboots and updates).
#    Updates must come from the same source: your own builds and Releases APKs have different keys.
adb install -r app/build/outputs/apk/release/app-release.apk
adb shell pm grant io.github.imicknl.sonossync android.permission.READ_LOGS

# 3. Turn on its accessibility service. This keeps it running from boot and allows the overlays.
#    It's added to the services that are already on, so those keep working.
S=io.github.imicknl.sonossync/.SonosSyncService
ON=$(adb shell settings get secure enabled_accessibility_services)
case "$ON" in null|"") ON=$S ;; *"$S"*) ;; *) ON="$ON:$S" ;; esac
adb shell settings put secure enabled_accessibility_services "$ON"
adb shell settings put secure accessibility_enabled 1
```

Press a volume button. That's all for most homes: see [Choosing the speaker](#choosing-the-speaker).

### Choosing the speaker

- **One soundbar** (a speaker with a TV input, such as a Playbar, Playbase, Beam, Arc or Ray): SonosSync
  finds it at startup and uses it.
- **Several soundbars, or none:** the first volume or audio button press shows a list of your Sonos rooms,
  soundbars first. Pick one with up/down and OK. That first press doesn't change the volume. Until you pick
  a speaker, each press shows the list again.
- **To change it later**, hold the audio button for about a second. The list opens with the current speaker
  marked. Back closes it without changes.

If the chosen speaker is switched off, SonosSync says it's not reachable. It never switches to another
speaker by itself.

You can also choose over ADB, which skips the first-run list:

```sh
adb shell am broadcast -n io.github.imicknl.sonossync/.ConfigReceiver --es room "Living Room"
# or: --es model S36           (comma-separated model numbers)
# or: --es host 192.168.1.50   (a fixed IP; it searches again if that stops answering)
# or: --ez reset true          (back to first-run setup)
```

Each choice replaces the earlier one: a room replaces a model and the other way round, and both replace a
picked speaker. A fixed IP keeps the room or model, which is used if that IP stops answering.

## Uninstall

```sh
adb uninstall io.github.imicknl.sonossync
```

The remote's buttons then work as before.

## Troubleshooting

Watch what SonosSync does while you press a volume button:

```sh
adb logcat -s SonosSync
```

| What you see | What to do |
|---|---|
| "SonosSync needs READ_LOGS" on screen | Run the `pm grant` command from [Install](#install), then turn the accessibility service off and on again, or reboot. |
| Nothing at all in the log when you press a button | Check that the TV outputs optical: `adb shell settings get global sound_output_device` should print `6`. Check that the service is on: `adb shell settings get secure enabled_accessibility_services`. |
| `speaker search found nothing` | The TV and the speaker must be on the same network. Guest networks and Wi-Fi client isolation block the search. Set a fixed IP with `--es host` instead. |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | The installed copy was signed with a different key, for example one you built yourself and an APK from Releases. Run `adb uninstall io.github.imicknl.sonossync`, then repeat all the [Install](#install) steps, since uninstalling removes the `READ_LOGS` grant. |
| It stopped after a TV firmware update | Run `adb logcat -s WindowManager:D \| grep interceptKeyTq` and press a volume button. If no lines appear, the firmware no longer logs key presses. Please open an issue with your firmware version. |

## Privacy and permissions

- `READ_LOGS`: the app reads the system log and keeps only the volume and audio key lines. It parses them in
  memory and doesn't store or send them anywhere. On Android 11 the permission can only be granted over ADB.
- `INTERNET`: only for plain HTTP on your LAN to the speaker, plus SSDP multicast for discovery.
- Accessibility service: requests no events and doesn't read the screen. It's only there so the app keeps
  running and can draw its overlays.

## How it works

1. `XiaomiKeyLogWatcher` follows `logcat -s WindowManager:D`, and `KeyLogParser` reads the lines. Each
   `interceptKeyTq` line is a real key event. Presses and releases alternate, and a release's dispatch line
   brings the two back in step if they drift apart.
2. `SonosSyncService` turns presses into steps. Steps that pile up while a request is in flight go out
   together as one `SetRelativeVolume`. The bar shows the expected value at once, then corrects itself to the
   speaker's answer.
3. `SoundPanel` is a focusable accessibility overlay that is added only while open, so it can't hold focus
   while hidden. Night Sound is `SetEQ NightMode`, and Speech Enhancement is `SetEQ DialogLevel`.
4. `SonosLocator` sends an SSDP `M-SEARCH` for `ZonePlayer`, then asks the first player that answers for
   the household's rooms (`ZoneGroupTopology`). A room counts as a soundbar when its device description
   offers the `HTControl` service. It picks the saved device ID, or else the saved room, or else a model set
   over ADB. Only when nothing is saved does it pick the one soundbar by itself.
5. `AudioKeyGesture` tells a short press of the audio button (the panel, on release) from a hold of 0.8 s
   (the speaker list).

## Development

```sh
./gradlew build      # compiles, runs the JVM tests and lint, as CI does
```

`hid/` contains descriptors for Android's `hid` tool. They emulate the remote, because `adb shell input
keyevent` takes a different path on this firmware:

```sh
adb push hid/xiaomi-audio-key.json /data/local/tmp/ && adb shell hid /data/local/tmp/xiaomi-audio-key.json
```

The audio key file uses the Xiaomi remote's own vendor and product IDs, so that the firmware's key layout
(keycode 350) applies. Mind what's on screen: emulated arrow and OK keys go to whatever has focus.

### Releasing

Releases must always be signed with the same key. Otherwise users can't update without uninstalling,
which removes the `READ_LOGS` grant. Create the key once, outside the repository, and keep a backup:

```sh
keytool -genkeypair -keystore ~/sonossync-release.jks -alias sonossync -keyalg RSA -keysize 4096 -validity 10000
base64 -i ~/sonossync-release.jks
```

Add these as repository secrets: `RELEASE_KEYSTORE_BASE64` (the base64 output), `RELEASE_KEYSTORE_PASSWORD`,
`RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD`. Then raise `versionCode` and `versionName` in
`app/build.gradle`, and push a tag such as `v1.0.1`. CI builds the signed APK and publishes it as a release.
Local builds without these variables are signed with the debug key.

## License

MIT. Not affiliated with or endorsed by Sonos, Google or Xiaomi. Sonos and the Sonos product names used here
(Playbar, Playbase, Beam, Arc, Ray, Era) are trademarks of Sonos, Inc. Google TV and Android TV are
trademarks of Google LLC. Xiaomi is a trademark of Xiaomi Inc.

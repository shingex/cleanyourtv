# Xiaomi MiTV-ASTR0 setup

This profile was prepared for the connected Xiaomi MiTV-ASTR0 / `blueplanet`, running HyperOS
`OS2.0.5.0.RSTAATV` on Android TV 11. Its settings and package inventory are saved in
`backup/2026-10-20-MiTV-ASTR0/`.

## Install

From the repository root, with the TV on the same network and USB debugging enabled:

```sh
TV_HOST=192.168.1.34 tools/disable.sh examples/xiaomi-mitv-astr0/debloat.txt
TV_HOST=192.168.1.34 TV_PACKAGE=com.ts.launcher STOCK_LAUNCHER=com.mitv.tvhome launcher/build-and-install.sh
```

The launcher uses a compact six-column grid without a dock background band. The first row sits near
the bottom of the initial screen, preserving space above it for the background. Baidu Netdisk, Xunlei
Cloud Drive, Yunshiting Xiaodianying, and Kumiao come first, followed by the remaining apps.
The Inputs pill opens Xiaomi's native source picker; this firmware exposes HDMI/AV input
services but does not resolve the standard Android passthrough intents.

On this firmware, CEC Active Source messages were received from a PS5 while the third-party
desktop remained visible. Reinitializing CEC did not complete the switch. As a compatibility path,
the desktop watches the two physical HDMI inputs for a disconnected/connecting → connected
transition and opens Xiaomi's native source player (HDMI 1 = source 23, HDMI 2 = source 24).
This runs only while the desktop has focus and the TV's `tvapp_one_touch_play` setting is enabled.
Existing connections at launch and connections established in another app do not switch away
from Home. On the current firmware an HDMI device can appear only as a CEC child input such as
`Hdmi1InputService/HDMI100004` while the physical input still reports disconnected; those child
inputs are mapped to the same HDMI source. Physical and CEC notifications for one source are
coalesced for two seconds so a single connection attempt opens the source player only once.
Some consoles keep the HDMI connection reported as connected while asleep, so the desktop also
keeps a one-pixel TvView on the connected input while Home has focus. It switches only after that
input reports unavailable and then available again; tuning an already-active source does not pull
the user away from Home. The TvView is made invisible after tuning because this firmware otherwise
keeps its protected SurfaceView active over video wallpapers, which can leave the next rotated
wallpaper black.
This handles new HDMI signals on the desktop; it does not replace system-wide CEC routing, and
the underlying firmware failure is not established.

Validation on 2026-10-23: release build, Lint and all 99 unit tests passed; the release APK was
installed over `com.ts.launcher`. The user confirmed that waking the PS5 from standby while
CleanYourTV was visible now switches automatically to HDMI 1. HDMI 2 and returning HOME with
the PS5 still on remain separate manual checks.

### Video wallpaper handoff to HDMI (2026-10-27)

The user reported intermittent failures when selecting an already-running PS5 from the native
source menu, followed by desktop stutter. On the old APK, `dumpsys media.player` confirmed that
the desktop's looping video player was still present while the native source popup was visible.
This establishes overlapping resource use; it does not by itself prove the cause of every failed
HDMI handshake.

The desktop now releases its wallpaper player before opening the source popup or starting an
automatic HDMI switch. Creation, ownership and release of preparing players all stay on the media
queue, and each texture is released after its player detaches. Wallpaper rotation pauses during
the source handoff. On return, video resumes after focus has remained on Home for 300 ms, so the
brief focus return between closing the popup and starting the TV player does not allocate another
decoder. Opening/canceling the menu keeps the current wallpaper selection.

The release build, Lint and all 99 JVM tests passed. After installation, three real-TV menu →
HDMI 1 → HOME cycles each established the HDMI 1 input session, showed no desktop media player
while the menu was open, and restored exactly one on Home. Canceling the menu also restored one
player. The user then repeated the menu → HDMI 1 → Home sequence with the remote and confirmed
that switching and returning were both normal. For later regressions, repeat this sequence and
include a quick menu cancellation and reopen.

This firmware filters third-party HOME apps by package name. The original `com.gathin.tvhome`
installs and opens, but HOME can resolve to Xiaomi `FallbackHome` even after setting the default.
The TV's own `MitvConfigParser` boot log lists `com.ts.launcher=511`; flag `0x4` is
`APP_WHITELIST_ALLOW_THIRDPARTY_HOME` in its framework. This profile therefore uses
`com.ts.launcher`, after checking that no existing app has that package name. The app's Java
namespace stays `com.gathin.tvhome`, so its main component is
`com.ts.launcher/com.gathin.tvhome.MainActivity`.
The current app-list entry uses `com.ts.launcher/com.gathin.tvhome.AppEntryActivity` in a separate
ordinary task, reusing the desktop UI. It was added as a temporary recovery path while HOME could
not return to CleanYourTV. It remains in this installation by choice, but is not a requirement or
design precedent: once HOME works, a separate ordinary task is unnecessary and can be removed in a
later scoped change. Both entries currently share the same settings and foreground service.

See [the 2026-10-22 investigation](../../docs/xiaomi-home-whitelist.md) for the evidence, migration
details, verification limits, and the distinction between the actual fix and temporary recovery aids.

Build this package directly with:

```sh
cd launcher
./gradlew assembleRelease -PlauncherApplicationId=com.ts.launcher
```

Use `TV_PACKAGE=com.ts.launcher` with `tools/theme.sh`, `tools/wallpaper_video.py`, and
`tools/unsplash_setup.py` so later updates write into the new app's external files directory.
Without that variable these tools still target the original package. Changing package names is
a fresh install: migrate the private settings/order files and external wallpapers before switching
HOME, updating any saved absolute wallpaper paths. Keep the old app and data until verification.

Keep `com.xiaomi.mitv.settings` enabled: it owns Wi-Fi and the native input picker. LM Ultimate can
disable this entire package when its `FallbackHome` is selected; do not use LM's stock-launcher
toggle on this TV. With the compatible package installed, disable only `com.mitv.tvhome` and set
the compatible main component as HOME.

The updater package `com.xiaomi.mitv.upgrade` is disabled. Its separate firmware activity is inside
the protected Xiaomi Settings package; Android refuses to disable that activity over ADB, so the
Settings package remains enabled for source selection and other TV controls.

## Restore

```sh
TV_HOST=192.168.1.34 tools/restore.sh examples/xiaomi-mitv-astr0/debloat.txt com.mitv.tvhome
```

This re-enables packages that were enabled before cleanup and restores the original Home app. The
recovery record is stored under `~/.cleanyourtv/`; keep it with the backup folder.

To re-enable only one disabled app without restoring everything:

```sh
TV_HOST=192.168.1.34 tools/tv.py 'pm enable --user 0 <package.name>'
```

Firmware updates can be re-enabled with `com.xiaomi.mitv.upgrade`.

## Change the dock or wallpaper

Edit the `dock_apps` list in `themes/xiaomi-mitv-astr0/config.json`, then apply it without rebuilding:

```sh
TV_HOST=192.168.1.34 TV_PACKAGE=com.ts.launcher tools/theme.sh themes/xiaomi-mitv-astr0
```

To set wallpapers, put pictures and videos in `themes/xiaomi-mitv-astr0/wallpapers/`, then run the
same command. The launcher cycles through them; set the interval in Launcher settings → Wallpaper
rotation. Existing root-level `wallpaper.jpg` and `wallpaper.mp4` files remain as a fallback when
the `wallpapers/` folder has no supported media. See
`themes/README.md` for supported formats and per-wallpaper location metadata.

## Manual checks

- Open CleanYourTV 桌面 and confirm six smaller tiles fit in each full row, with no background band
  behind the first row and the four preferred apps still first in the requested order.
- Move focus across all six columns and between rows, then open an app and confirm it launches.
- Move down to the next row, then back up: the first row returns to the bottom and restores the
  background space above it.
- Open Inputs and select the connected HDMI source, then try AV and TV only if those sources are in
  use. The Xiaomi source picker was verified to show HDMI 1, HDMI 2, TV, AV, and DTMB.
- With instant play enabled, put the PS5 into standby, return to CleanYourTV, then wake the PS5 with
  its controller: HDMI 1 should open automatically. Press HOME with the PS5 still on: the desktop
  should stay visible. Repeat on HDMI 2 if available. Verify these on the real TV after installation.
- Check Settings, voice control, casting/mirroring, and the USB audio connection.
- When finished, turn off USB and network debugging on the TV and revoke this computer's debugging
  authorization. A USB-powered audio device may briefly lose power while debugging or rebooting.

### Remote settings menu

The Xiaomi Bluetooth remote's `/vendor/usr/keylayout/Vendor_2717_Product_32b8.kl`
maps Linux key 127 to Android `MENU` (keycode 82). This profile sets
`settings_key_keycodes: [82]` and `settings_key_panel: true` so this button opens
the launcher's frosted settings menu. Standard `KEYCODE_SETTINGS` is also supported.
This binding is handled only by the desktop Activity. Leave
`com.ts.launcher/com.gathin.tvhome.HomeKeyService` disabled: other apps retain
their own Settings/Menu-key behavior. The Xiaomi voice-assistant accessibility
service remains enabled independently.

MENU opens the desktop settings on the initial key-down (`repeatCount == 0`).
Xiaomi can deliver MENU with `FLAG_CANCELED`, so waiting for an uncanceled key-up
silently ignores the button. Repeats and key-up are consumed without reopening;
the handling stays inside the desktop Activity and needs no accessibility service.

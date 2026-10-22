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
- Check Settings, voice control, casting/mirroring, and the USB audio connection.
- When finished, turn off USB and network debugging on the TV and revoke this computer's debugging
  authorization. A USB-powered audio device may briefly lose power while debugging or rebooting.
